package app.lawnchair.smartspace.glance

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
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
 * Origami: the 2-row At a Glance's bold layout for one card (see [GlanceBold]).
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

    // Origami: the plate's padding without drawing it (the wide Glance draws one plate behind all of it)
    private var plateDrawn = true

    // Origami: room for the page dots inside the plate's bottom edge (BcSmartspaceCard.setTallBottomInset):
    // [dotsRoom] wanted (dots + gap), down to [dotsMinRoom] (dots alone) when the slot is short
    private var dotsRoom = 0
    private var dotsMinRoom = 0
    private var dotsRoomUsed = 0

    private var textColor = Color.WHITE
    private var accentColor = Color.WHITE
    private var colorsSet = false

    private var eyebrowIconSource: Icon? = null
    private var eyebrowIcon: Drawable? = null
    private var supportIconSource: Icon? = null
    private var supportIcon: Drawable? = null
    private var visualSources: List<Icon> = emptyList()

    // Origami (2 Jan 2027, video 18486): the pictures are left out while the text wouldn't fit beside them
    private var visualsGaveWay = false

    // Origami (EG PR #69, 2 Jan 2027): a one-line headline too long at its smallest size wraps to
    // two lines when the block has the height (GlanceWideSpace.headlineLines), never "…" first
    private var headlineWrapped = false
    private var visualStyle: GlanceBold.VisualStyle? = null
    private var colorsApplied = false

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
     *
     * Fold: a re-post that changes nothing touches nothing (no text, drawable, colour or layout
     * is set again), so a source posting every second doesn't redraw the card. A running
     * countdown is counted down here, from its end time, rolling only the digits that change.
     */
    fun bind(content: GlanceBold.Content, buttons: List<GlanceButton>, sameCard: Boolean) {
        val old = this.content
        this.content = content
        val animate = sameCard && old != null && ValueAnimator.areAnimatorsEnabled() && isShown
        var layoutChanged = false

        // 1. eyebrow
        val eyebrowText = eyebrowText(content)
        eyebrow.isVisible = eyebrowText != null
        if (!TextUtils.equals(eyebrow.text, eyebrowText)) {
            eyebrow.text = eyebrowText
            layoutChanged = true
        }
        if (content.eyebrowIcon == null) {
            eyebrowIcon = null
            eyebrowIconSource = null
        } else if (eyebrowIcon == null || !GlanceBoldIcons.same(eyebrowIconSource, content.eyebrowIcon)) {
            eyebrowIcon = GlanceBoldIcons.load(context, content.eyebrowIcon, R.dimen.glance_bold_eyebrow_icon)
            eyebrowIconSource = content.eyebrowIcon
            eyebrowIcon?.setTint(accentColor)
        }
        if (eyebrow.compoundDrawablesRelative[0] !== eyebrowIcon) {
            eyebrow.setCompoundDrawablesRelative(eyebrowIcon, null, null, null)
            layoutChanged = true
        }
        if (!TextUtils.equals(eyebrow.contentDescription, content.eyebrow)) eyebrow.contentDescription = content.eyebrow

        // 2. headline (or the live date)
        date.isVisible = content.headlineIsDate
        headline.isVisible = !content.headlineIsDate
        val headlineLines = if (headlineWrapped && content.headlineMaxLines == 1) 2 else content.headlineMaxLines
        if (headline.maxLines != headlineLines) headline.maxLines = headlineLines
        if (date.maxLines != 1) date.maxLines = 1
        val features = if (content.numeric) "tnum" else null
        if (headline.fontFeatureSettings != features) headline.fontFeatureSettings = features
        if (content.countdownEndsAt != null && !content.headlineIsDate) {
            // Fold: counted down here; a post of the same second changes nothing
            if (headline.translationY != 0f || headline.alpha != 1f) {
                headline.animate().cancel()
                headline.translationY = 0f
                headline.alpha = 1f
            }
            if (updateCountdown(animate)) layoutChanged = true
        } else {
            stopCountdown()
            val headlineChanged = !TextUtils.equals(headline.text?.toString(), content.headline.toString())
            if (!TextUtils.equals(headline.text, content.headline)) {
                headline.text = content.headline
                layoutChanged = true
            }
            if (animate && headlineChanged && !content.headlineIsDate) tick(headline)
        }

        // progress
        val p = content.progress
        val start = content.progressStartAt
        val end = content.progressEndAt
        if (progress.isVisible != (p != null || start != null)) {
            progress.isVisible = p != null || start != null
            layoutChanged = true
        }
        if (start != null && end != null) {
            // Fold: fills smoothly by itself; the same timeline again is a no-op
            progress.setTimeline(start, end)
        } else if (p != null) {
            progress.setProgress(p, animate && (old?.progress != null || old?.progressStartAt != null))
        }

        // 3. supporting line
        val supportText = content.support
        support.isVisible = !supportText.isNullOrEmpty()
        // Origami: with parts, the line shows what fits its real width (refitted on every measure,
        // so fold/unfold and Normal/Full width refit it); whole parts only, never a mid-word "…".
        val fitView = support as? GlanceFitTextView
        val supportChanged = if (fitView != null) {
            fitView.fit.set(supportText, content.supportParts, content.supportLead)
        } else {
            !TextUtils.equals(support.text, supportText).also { same -> if (!same) support.text = supportText }
        }
        if (supportChanged) layoutChanged = true
        // TalkBack reads the whole line, whatever was dropped to fit
        val supportDescription = if (content.supportParts != null) supportText else null
        if (!TextUtils.equals(support.contentDescription, supportDescription)) support.contentDescription = supportDescription
        if (content.supportIcon == null) {
            supportIcon = null
            supportIconSource = null
        } else if (supportIcon == null || !GlanceBoldIcons.same(supportIconSource, content.supportIcon)) {
            supportIcon = GlanceBoldIcons.load(context, content.supportIcon, R.dimen.glance_bold_support_icon)
            supportIconSource = content.supportIcon
        }
        if (support.compoundDrawablesRelative[0] !== supportIcon) {
            support.setCompoundDrawablesRelative(supportIcon, null, null, null)
            layoutChanged = true
        }
        if (animate && supportChanged && old?.support != null) fade(support)

        val visualsChanged = bindVisuals(content)
        val buttonsChanged = setButtons(buttons)
        if (visualsChanged || buttonsChanged) layoutChanged = true
        if (!colorsApplied || visualsChanged || buttonsChanged) applyColors()
        if (layoutChanged) requestLayout()
    }

    // ---- Fold: the countdown, counted here from its end time (Chronometer-style) ----

    private val roll = GlanceRollingDigits.Roll()
    private var rollAnimator: ValueAnimator? = null
    private var countdownText: String? = null
    private val countdownTick = Runnable { onCountdownTick() }

    /**
     * Shows the time left now. Only the characters that changed roll, briefly; the digits keep
     * one width so nothing shifts. Returns true when the text's length changed (it needs
     * fitting again).
     */
    private fun updateCountdown(animate: Boolean): Boolean {
        val endsAt = content?.countdownEndsAt ?: return false
        val now = System.currentTimeMillis()
        val text = GlanceBold.formatRemaining(GlanceCountdown.rollingRemaining(endsAt, now, ROLL_MS))
        val previous = countdownText
        scheduleCountdown(endsAt, now)
        if (previous == text && headline.text is android.text.Spanned) return false
        countdownText = text
        val rolls = animate && previous != null && previous.length == text.length
        rollAnimator?.cancel()
        roll.fraction = if (rolls) 0f else 1f
        headline.text = GlanceRollingDigits.build(text, if (rolls) previous else null, roll)
        headline.contentDescription = text
        if (rolls) {
            rollAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = ROLL_MS
                interpolator = Interpolators.EMPHASIZED_DECELERATE
                addUpdateListener {
                    roll.fraction = it.animatedValue as Float
                    headline.invalidate()
                }
                start()
            }
        }
        return previous?.length != text.length
    }

    private fun onCountdownTick() {
        val c = content ?: return
        if (c.countdownEndsAt == null || c.headlineIsDate) return
        val animate = ValueAnimator.areAnimatorsEnabled() && isShown
        if (updateCountdown(animate)) requestLayout()
    }

    /**
     * Next tick half a roll before the shown second changes, so the roll is half done on the
     * second (GlanceCountdown.rollingTickDelay), while there's time left and we're on screen.
     */
    private fun scheduleCountdown(endsAt: Long, now: Long) {
        removeCallbacks(countdownTick)
        val remaining = endsAt - now
        if (remaining <= 0 || !isAttachedToWindow || windowVisibility != VISIBLE) return
        postDelayed(countdownTick, GlanceCountdown.rollingTickDelay(endsAt, now, ROLL_MS, TICK_LATE_MS))
    }

    private fun stopCountdown() {
        removeCallbacks(countdownTick)
        rollAnimator?.cancel()
        rollAnimator = null
        roll.fraction = 1f
        countdownText = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        onCountdownTick()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(countdownTick)
        rollAnimator?.end()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        // Catch up at once when the home screen comes back (no roll), and stop ticking unseen
        if (visibility == VISIBLE) onCountdownTick() else removeCallbacks(countdownTick)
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

    /** Returns true when the visuals were rebuilt or restyled. */
    private fun bindVisuals(content: GlanceBold.Content): Boolean {
        val icons = content.visuals
        if (icons.isEmpty()) {
            if (visual.childCount == 0 && !visual.isVisible) return false
            visual.isVisible = false
            visual.removeAllViews()
            visualSources = emptyList()
            return true
        }
        visual.isVisible = !visualsGaveWay
        if (icons.size == visualSources.size && icons.indices.all { GlanceBoldIcons.same(icons[it], visualSources[it]) } &&
            visual.childCount == icons.size
        ) {
            // Fold: unchanged visuals are left alone unless their style changed
            if (visualStyle == content.visualStyle) return false
            visualStyle = content.visualStyle
            (0 until visual.childCount).forEach { styleVisual(visual.getChildAt(it) as ImageView, content.visualStyle) }
            return true
        }
        visualStyle = content.visualStyle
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
            view.layoutParams = lp // Fold: styleVisual sizes the crest's disc from it
            styleVisual(view, content.visualStyle)
            visual.addView(view, lp)
        }
        return true
    }

    private fun styleVisual(view: ImageView, style: GlanceBold.VisualStyle) {
        when (style) {
            GlanceBold.VisualStyle.PLAIN -> {
                view.imageTintList = null
                view.clipToOutline = false
                view.elevation = 0f
                // Fold: a crest that barely shows over the wallpaper (a navy crest on a dark
                // one) gets a soft light disc behind it (dark disc over light wallpapers)
                val darkBackdrop = isLight(textColor)
                if (GlanceCrestContrast.needsBacking(view.drawable, darkBackdrop)) {
                    view.background = GlanceCrestContrast.backing(darkBackdrop)
                    val size = view.layoutParams?.width?.takeIf { it > 0 } ?: visualSize
                    val pad = (size * GlanceCrestContrast.PAD_FRACTION).roundToInt()
                    view.setPadding(pad, pad, pad, pad)
                } else {
                    view.background = null
                    view.setPadding(0, 0, 0, 0)
                }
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

    /** Returns true when the buttons were rebuilt. */
    private fun setButtons(list: List<GlanceButton>): Boolean {
        if (list == buttons && buttonsGroup.childCount == list.size) return false
        buttons = list
        buttonsGroup.removeAllViews()
        val gap = resources.getDimensionPixelSize(R.dimen.glance_bold_button_gap)
        list.forEachIndexed { i, button ->
            val view = LayoutInflater.from(context).inflate(R.layout.glance_bold_button, buttonsGroup, false) as TextView
            GlanceButtonStyle.bindContent(view, button)
            (view.layoutParams as? MarginLayoutParams)?.marginStart = if (i == 0) 0 else gap
            view.setOnClickListener { GlanceButtons.press(it.context, button) }
            buttonsGroup.addView(view)
        }
        buttonsGroup.isVisible = list.isNotEmpty()
        return true
    }

    /** Some card has buttons: every card keeps their row free, so none jumps. */
    fun setReserveButtons(reserve: Boolean) {
        if (reserveButtons == reserve) return
        reserveButtons = reserve
        requestLayout()
    }

    /**
     * A soft translucent plate behind the block (Glass and blur on for widgets). [drawn] false
     * keeps the plate's spacing but leaves the drawing to the host (the wide Glance's one plate).
     */
    @JvmOverloads
    fun setPlate(on: Boolean, drawn: Boolean = true) {
        if (plate == on && plateDrawn == drawn) {
            // The look (soft / frosted) may have changed
            if (on && drawn) applyColors()
            return
        }
        plate = on
        plateDrawn = drawn
        applyPlatePadding()
        applyColors()
        requestLayout()
    }

    /** The plate's own top/bottom padding (0 with no plate); the dots sit this far above its bottom. */
    val plateInset: Int
        get() = if (plate) resources.getDimensionPixelSize(R.dimen.glance_bold_plate_padding_vertical) else 0

    /** Origami: the page dots sit inside this block's plate, at its bottom-left. */
    val dotsInside: Boolean
        get() = plate && dotsRoom > 0

    /**
     * Origami: keeps [room] px (the dots and their gap) free inside the plate's bottom edge, so the
     * page dots sit inside it; shrinks to [minRoom] (the dots alone) before the headline gives way.
     */
    fun setDotsRoom(room: Int, minRoom: Int) {
        val r = room.coerceAtLeast(0)
        val m = minRoom.coerceIn(0, r)
        if (dotsRoom == r && dotsMinRoom == m) return
        dotsRoom = r
        dotsMinRoom = m
        dotsRoomUsed = r
        applyPlatePadding()
        requestLayout()
    }

    private fun applyPlatePadding() {
        val h = if (plate) resources.getDimensionPixelSize(R.dimen.glance_bold_plate_padding_horizontal) else 0
        val v = plateInset
        setPadding(h, v, h, v + if (plate) dotsRoomUsed else 0)
    }

    fun setTextColor(color: Int) {
        if (colorsSet && textColor == color) return
        colorsSet = true
        textColor = color
        accentColor = accentFor(context, color)
        applyColors()
    }

    private fun applyColors() {
        colorsApplied = true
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
        background = if (plate && plateDrawn) plateDrawable(context, textColor) else null
    }

    /** Tonal accent pill; a primary button (a ringing timer's Stop) is filled with the accent. */
    private fun styleButton(view: TextView) {
        val button = view.tag as? GlanceButton
        val primary = button?.primary == true
        val radius = resources.getDimension(R.dimen.glance_bold_button_height) / 2f
        val fill = if (primary) GlanceButtonStyle.primaryFill(context, textColor) else ColorUtils.setAlphaComponent(accentColor, TONAL_ALPHA)
        val label = if (primary) GlanceButtonStyle.onPrimary(context, fill) else textColor
        view.setTextColor(label)
        view.background = GlanceButtonStyle.pill(radius, fill, label)
        GlanceButtonStyle.shadow(view, !primary)
        if (button != null) {
            GlanceButtonStyle.applyIcon(
                view,
                button,
                label,
                resources.getDimensionPixelSize(R.dimen.glance_bold_button_icon_size),
                resources.getDimensionPixelSize(R.dimen.glance_bold_button_icon_gap),
            )
        }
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
        if (plate && dotsRoom > 0) {
            // Origami: dots inside the plate: a short slot takes the gap above the dots first
            val full = wanted - dotsRoomUsed + dotsRoom
            val over = if (heightMode != MeasureSpec.UNSPECIFIED && heightLimit in 1 until full) full - heightLimit else 0
            val used = (dotsRoom - over).coerceAtLeast(dotsMinRoom)
            if (used != dotsRoomUsed) {
                dotsRoomUsed = used
                applyPlatePadding()
            }
            wanted = blockHeight()
        }
        val deficit = if (heightMode != MeasureSpec.UNSPECIFIED && heightLimit in 1 until wanted) wanted - heightLimit else 0
        if (deficit > 0) wanted = heightLimit
        // Origami (2 Jan 2027): a short slot (the wide Glance's 80 dp hero) squeezes the headline
        // first, then an empty progress track, then the eyebrow and supporting lines to their text
        val fullSlots = app.lawnchair.smartspace.glance.wide.GlanceWideSpace.BoldSlots(
            eyebrowSlot,
            headlineSlot,
            progressSlot,
            supportSlot,
            if (reserveButtons) buttonsSlot else 0,
        )
        val slots = if (deficit > 0) {
            app.lawnchair.smartspace.glance.wide.GlanceWideSpace.squeezeBold(
                limit = heightLimit - paddingTop - paddingBottom - headlineGap,
                wanted = fullSlots,
                headlineMin = (headlineMin * LINE_FACTOR).roundToInt(),
                progressShown = progress.isVisible,
                eyebrowMin = (eyebrow.textSize * LINE_FACTOR).roundToInt(),
                supportMin = (support.textSize * LINE_FACTOR).roundToInt(),
            )
        } else {
            fullSlots
        }
        fitSlot(eyebrow, slots.eyebrow)
        fitSlot(support, slots.support)
        if (c != null && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val total = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val visualWidth = if (visual.childCount > 0) {
                val size = if (visual.childCount > 1) visualPairSize else visualSize
                visual.childCount * size + (visual.childCount - 1) * visualGap / 2 + visualGap
            } else {
                0
            }
            // Origami: text wins over the pictures (GlanceWideSpace.visualsGiveWay): a narrow card
            // drops a match's crests rather than cutting "Man City v Spurs" to "Man C…"
            visualsGaveWay = visual.childCount > 0 &&
                app.lawnchair.smartspace.glance.wide.GlanceWideSpace.visualsGiveWay(total - visualWidth, textNeeds(c, total - visualWidth))
            val shown = visual.childCount > 0 && !visualsGaveWay
            if (visual.isVisible != shown) visual.isVisible = shown
            val textWidth = total - (if (shown) visualWidth else 0)
            val slot = if (deficit > 0) slots.headline else max(headlineSlot - deficit, (headlineMin * LINE_FACTOR).roundToInt())
            val head = if (c.headlineIsDate) date else headline
            val ownLines = if (c.headlineIsDate) 1 else c.headlineMaxLines
            // Origami: shrink to 24 sp first; still too long on one line: two lines of 24 sp when
            // the block has the height for them (the slot grows by the difference), "…" last
            val twoLines = 2 * (headlineMin * LINE_FACTOR).roundToInt()
            val extra = (twoLines - slot).coerceAtLeast(0)
            val spare = if (heightMode == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else heightLimit - wanted
            val minPaint = TextPaint(head.paint).apply { textSize = headlineMin }
            val oneLineFits = Layout.getDesiredWidth(head.text ?: "", minPaint) <=
                textWidth - head.compoundPaddingLeft - head.compoundPaddingRight
            val lines = if (c.headlineIsDate) {
                1
            } else {
                app.lawnchair.smartspace.glance.wide.GlanceWideSpace.headlineLines(ownLines, oneLineFits, extra, spare)
            }
            headlineWrapped = lines > ownLines
            if (!c.headlineIsDate && headline.maxLines != lines) headline.maxLines = lines
            if (headlineWrapped) wanted += extra
            fitHeadline(head, textWidth, lines, if (headlineWrapped) twoLines else slot, smallest = headlineWrapped)
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(wanted, MeasureSpec.EXACTLY))
    }

    /**
     * The widths (px) the block's lines need to be shown whole: the eyebrow, the supporting line
     * with all its parts and the headline at its smallest size (on its lines: fits [room] or not).
     */
    private fun textNeeds(c: GlanceBold.Content, room: Int): List<Float> {
        val needs = ArrayList<Float>(3)
        fun chrome(v: TextView) = (v.compoundPaddingLeft + v.compoundPaddingRight).toFloat()
        if (eyebrow.isVisible && !eyebrow.text.isNullOrEmpty()) {
            needs += Layout.getDesiredWidth(eyebrow.text, eyebrow.paint) + chrome(eyebrow)
        }
        if (support.isVisible) {
            val full = (support as? GlanceFitTextView)?.fit?.textFor(Int.MAX_VALUE / 2) ?: support.text
            if (!full.isNullOrEmpty()) needs += Layout.getDesiredWidth(full, support.paint) + chrome(support)
        }
        val head = if (c.headlineIsDate) date else headline
        val text = head.text
        if (!text.isNullOrEmpty()) {
            val paint = TextPaint(head.paint).apply { textSize = headlineMin }
            val lines = if (c.headlineIsDate) 1 else c.headlineMaxLines
            needs += if (lines <= 1) {
                Layout.getDesiredWidth(text, paint) + chrome(head)
            } else if (fits(text, paint, (room - chrome(head).toInt()).coerceAtLeast(1), lines)) {
                0f
            } else {
                Float.MAX_VALUE
            }
        }
        return needs
    }

    /** A one-line slot ([eyebrow], [support]) [height] px tall, its line height with it. Set inside onMeasure. */
    private fun fitSlot(view: TextView, height: Int) {
        val lp = view.layoutParams ?: return
        if (lp.height != height) lp.height = height
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && height > 0 && view.lineHeight != height) view.lineHeight = height
    }

    /**
     * Largest size from 40sp (30sp on two lines) down to 24sp that fits; [smallest]: a one-line
     * headline wrapped to two lines, drawn at 24sp. Ellipsizes only when even that doesn't fit.
     */
    private fun fitHeadline(view: TextView, width: Int, lines: Int, slot: Int, smallest: Boolean = false) {
        if (width <= 0) return
        val available = width - view.compoundPaddingLeft - view.compoundPaddingRight
        if (available <= 0) return
        val cap = if (smallest) headlineMin else min(if (lines > 1) headlineTwoLineMax else headlineMax, slot / LINE_FACTOR)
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
        /**
         * Origami: the Glance's background plate for text in [textColor]: the soft feathered plate,
         * or with "Frosted glass" on, the same frosted home-backdrop glass as the wide layouts'
         * small cards ([app.lawnchair.theme.blur.BlurTokens.GlanceWideTileBackground], the
         * widgets' Glass & blur switch; a plain translucent plate when glass is off).
         */
        @JvmStatic
        @JvmOverloads
        fun plateDrawable(context: Context, textColor: Int, underGlass: Boolean = false): Drawable {
            val res = context.resources
            val frosted = runCatching { app.lawnchair.preferences.PreferenceManager.getInstance(context).glanceBoldPlateFrosted.get() }.getOrDefault(false)
            // Origami (build 332): the wide Glance's one plate ([underGlass]) is the one frosted
            // layer again, as the cover's; the small cards on it are a light tint only (no second
            // blur, GlanceWideStyle.tintOnly), which is what build 328's "frosted on frosted" needed.
            if (frosted) {
                val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { context.getColor(if (isLight(textColor)) android.R.color.system_neutral1_900 else android.R.color.system_neutral1_50) }
                        .getOrDefault(if (isLight(textColor)) Color.BLACK else Color.WHITE)
                } else {
                    if (isLight(textColor)) Color.BLACK else Color.WHITE
                }
                val d = runCatching { app.lawnchair.theme.blur.BlurTokens.GlanceWideTileBackground.resolve(context) }.getOrNull() ?: GradientDrawable()
                d.cornerRadius = res.getDimension(R.dimen.glance_bold_plate_corner)
                // Origami (build 372): with nothing to blur (a live wallpaper and Shizuku not
                // running, and no still of it yet) a 20% tint alone was invisible and the plate
                // looked gone. Then it is the soft plate's tint, so it never disappears.
                val plain = ColorUtils.setAlphaComponent(if (isLight(textColor)) Color.BLACK else Color.WHITE, Color.alpha(if (isLight(textColor)) PLATE_DARK else PLATE_LIGHT))
                if (d is app.lawnchair.theme.blur.GlassDrawable) {
                    d.setColor(ColorUtils.setAlphaComponent(base, FROSTED_ALPHA))
                    d.setPlainTintColor(plain)
                } else {
                    d.setColor(plain)
                }
                return d
            }
            // Fold: feathered plate, no stroke, drawn inside the view so no bound clips it into a line.
            // Dark glass under light text, light glass under dark text.
            return FeatheredPlateDrawable(
                color = if (isLight(textColor)) PLATE_DARK else PLATE_LIGHT,
                radius = res.getDimension(R.dimen.glance_bold_plate_corner),
                feather = res.getDimension(R.dimen.glance_bold_plate_feather),
            )
        }

        /** As the wide layouts' small cards (GlanceWideStyle.plate, not strong). */
        private const val FROSTED_ALPHA = 0x33

        private const val SUPPORT_ALPHA = 0.8f
        private const val TRACK_ALPHA = 0.28f
        private const val TONAL_ALPHA = 0x47
        private const val TICK_FROM_ALPHA = 0.25f
        private const val TICK_MS = 280L

        // Fold: a countdown's changed digits roll for this long, half done on the second; a tick
        // too close to that falls back to just after the second
        private const val ROLL_MS = 240L
        private const val TICK_LATE_MS = 8L
        private const val LINE_FACTOR = 1.2f
        // Fold: strong enough to actually back the text on a busy wallpaper (it is opt-in); at
        // 20% black, feathered, it was invisible on a dark wallpaper and the switch looked dead.
        private const val PLATE_DARK = 0x66000000
        private const val PLATE_LIGHT = 0x73FFFFFF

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
