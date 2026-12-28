package app.lawnchair.smartspace

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.text.layoutDirection
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import app.lawnchair.smartspace.glance.GlanceButton
import app.lawnchair.smartspace.glance.GlanceButtons
import app.lawnchair.smartspace.glance.GlanceSubtitleRow
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.smartspace.model.hasIntent
import com.android.launcher3.R
import java.util.Locale
import java.util.UUID

class BcSmartspaceCard @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    private var baseActionIconSubtitleView: DoubleShadowTextView? = null
    private var dateView: IcuDateTextView? = null
    private var dndImageView: ImageView? = null
    private var extrasGroup: ViewGroup? = null
    private var iconDrawable: DoubleShadowIconDrawable? = null
    private var iconSource: Icon? = null
    private var iconTintColor = 0
    private var nextAlarmImageView: ImageView? = null
    private var nextAlarmTextView: TextView? = null
    private var subtitleTextView: TextView? = null
    private lateinit var target: SmartspaceTarget
    private var titleTextView: TextView? = null
    private var topPadding = 0
    private var usePageIndicatorUi = false

    // Fold: a posted card's buttons (open cards API), shown after the subtitle.
    private var glanceButtonsGroup: ViewGroup? = null
    private var glanceButtons: List<GlanceButton> = emptyList()
    private var glanceTextColor = Color.WHITE

    // Fold: the 2-row Glance layout (see setTall)
    private var tall = false
    private var childHeights: IntArray? = null
    private var subtitleMarginTop = -1
    private var titleLineHeight = 0
    private var titleGravity = -1
    private var reserveButtons = false
    private var tallBottomInset = 0
    private var bottomPadding = 0

    override fun onFinishInflate() {
        super.onFinishInflate()
        dateView = findViewById(R.id.date)
        titleTextView = findViewById(R.id.title_text)
        subtitleTextView = findViewById(R.id.subtitle_text)
        baseActionIconSubtitleView = findViewById(R.id.base_action_icon_subtitle)
        extrasGroup = findViewById(R.id.smartspace_extras_group)
        topPadding = paddingTop
        bottomPadding = paddingBottom // Fold
        glanceButtonsGroup = findViewById(R.id.glance_buttons) // Fold
        titleLineHeight = (titleTextView ?: dateView)?.lineHeight ?: 0 // Fold
        extrasGroup?.let {
            dndImageView = it.findViewById(R.id.dnd_icon)
            nextAlarmImageView = it.findViewById(R.id.alarm_icon)
            nextAlarmTextView = it.findViewById(R.id.alarm_text)
        }
    }

    /**
     * Fold: lays the card out for a Glance 2 grid rows tall, like Pixel's large At a Glance: a
     * fixed block of a one-line title (or date) that shrinks from 28sp to 20sp to fit and then
     * ellipsizes, a one-line subtitle, and room for a posted card's buttons (reserved on every card
     * while any card has buttons). The block is the same height on every card and centred in the
     * space above the page dots, so nothing moves when the cards change.
     */
    fun setTall(tall: Boolean) {
        if (this.tall == tall) return
        this.tall = tall
        gravity = if (tall) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.TOP or Gravity.START
        updateTallPadding()
        // The content wraps so the card's gravity can centre it.
        val heights = childHeights ?: IntArray(childCount) { getChildAt(it).layoutParams.height }
            .also { childHeights = it }
        for (i in 0 until minOf(childCount, heights.size)) {
            val child = getChildAt(i)
            val lp = child.layoutParams
            lp.height = if (tall) ViewGroup.LayoutParams.WRAP_CONTENT else heights[i]
            child.layoutParams = lp
        }
        findViewById<View>(R.id.top_padding)?.visibility = if (tall) View.GONE else View.VISIBLE
        extrasGroup?.visibility = if (tall) View.GONE else View.INVISIBLE
        val subtitleRow = findViewById<View>(R.id.glance_subtitle_row)
            ?: findViewById(R.id.smartspace_subtitle_group)
        (subtitleRow as? GlanceSubtitleRow)?.forceStacked = tall
        (subtitleRow?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            if (subtitleMarginTop < 0) subtitleMarginTop = lp.topMargin
            lp.topMargin = if (tall) {
                resources.getDimensionPixelSize(R.dimen.glance_tall_subtitle_margin_top)
            } else {
                subtitleMarginTop
            }
            subtitleRow.layoutParams = lp
        }

        val lineHeight = if (tall) {
            resources.getDimensionPixelSize(R.dimen.glance_tall_title_line_height)
        } else {
            titleLineHeight
        }
        listOfNotNull(titleTextView, dateView).forEach { view ->
            if (!tall) {
                view.setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.enhanced_smartspace_title_size))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && lineHeight > 0) view.lineHeight = lineHeight
            // Fold: one line in a fixed slot, centred in it, so a smaller (fitted) title or a
            // card without an icon keeps the block the same height
            if (titleGravity < 0) titleGravity = view.gravity
            view.gravity = if (tall) (titleGravity and Gravity.VERTICAL_GRAVITY_MASK.inv()) or Gravity.CENTER_VERTICAL else titleGravity
            if (tall || view === titleTextView) view.maxLines = 1
            if (tall) view.ellipsize = TextUtils.TruncateAt.END
            val lp = view.layoutParams
            lp.height = if (tall) resources.getDimensionPixelSize(R.dimen.glance_tall_title_slot) else ViewGroup.LayoutParams.WRAP_CONTENT
            view.layoutParams = lp
        }
        baseActionIconSubtitleView?.setTextSize(
            TypedValue.COMPLEX_UNIT_PX,
            resources.getDimension(if (tall) R.dimen.glance_tall_subtitle_size else R.dimen.enhanced_smartspace_subtitle_size),
        )
        updateTallSubtitleSlot()
        if (::target.isInitialized) setSmartspaceTarget(target, usePageIndicatorUi)
        requestLayout()
    }

    /** Fold: reserve the buttons' row on this card (2-row Glance) because some card has buttons. */
    fun setTallReserveButtons(reserve: Boolean) {
        if (reserveButtons == reserve) return
        reserveButtons = reserve
        updateTallSubtitleSlot()
    }

    /** Fold: space kept free below the block for the page dots (2-row Glance). */
    fun setTallBottomInset(inset: Int) {
        if (tallBottomInset == inset) return
        tallBottomInset = inset
        updateTallPadding()
    }

    private fun updateTallPadding() {
        setPadding(
            paddingLeft,
            if (tall) 0 else topPadding,
            paddingRight,
            if (tall) tallBottomInset else bottomPadding,
        )
    }

    /** Fold: the subtitle (and buttons) area takes a fixed height in the 2-row Glance. */
    private fun updateTallSubtitleSlot() {
        val subtitleSlot = resources.getDimensionPixelSize(R.dimen.glance_tall_subtitle_slot)
        val buttonsSlot = if (reserveButtons) {
            resources.getDimensionPixelSize(R.dimen.glance_tall_button_row_gap) +
                resources.getDimensionPixelSize(R.dimen.glance_button_height)
        } else {
            0
        }
        val row = findViewById<View>(R.id.glance_subtitle_row)
        if (row is GlanceSubtitleRow) {
            row.tallSubtitleSlot = if (tall) subtitleSlot else 0
            row.tallFixedHeight = if (tall) subtitleSlot + buttonsSlot else 0
            return
        }
        // The date card: no buttons of its own, but the same block height as the others.
        val group = findViewById<View>(R.id.smartspace_subtitle_group) ?: return
        val lp = group.layoutParams
        lp.height = if (tall) subtitleSlot + buttonsSlot else ViewGroup.LayoutParams.WRAP_CONTENT
        group.layoutParams = lp
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Fold: 2-row Glance: the title shrinks (28sp down to 20sp) to fit on its line, then
        // ellipsizes; it never wraps.
        if (tall && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            listOfNotNull(titleTextView, dateView).forEach { fitTallTitle(it, MeasureSpec.getSize(widthMeasureSpec)) }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun fitTallTitle(view: TextView, cardWidth: Int) {
        val available = cardWidth - paddingLeft - paddingRight -
            view.compoundPaddingLeft - view.compoundPaddingRight
        if (available <= 0) return
        val maxSize = resources.getDimension(R.dimen.glance_tall_title_size)
        val minSize = resources.getDimension(R.dimen.glance_tall_title_min_size)
        val step = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics).coerceAtLeast(1f)
        val text = view.text?.toString().orEmpty()
        val paint = android.text.TextPaint(view.paint)
        var size = maxSize
        while (size > minSize) {
            paint.textSize = size
            if (paint.measureText(text) <= available) break
            size = (size - step).coerceAtLeast(minSize)
        }
        if (view.textSize != size) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    fun setSmartspaceTarget(target: SmartspaceTarget, multipleCards: Boolean) {
        this.target = target
        val headerAction = target.headerAction
        val baseAction = target.baseAction
        usePageIndicatorUi = multipleCards

        if (headerAction != null) {
            // Fold: keep the same drawable while the icon is unchanged, so a text-only update
            // (a ticking timer, a new temperature) doesn't reload the icon and flicker.
            if (iconDrawable == null || !isSameIcon(iconSource, headerAction.icon)) {
                iconDrawable = BcSmartSpaceUtil.getIconDrawable(headerAction.icon, context)
                    ?.let { DoubleShadowIconDrawable(it, context) }
                iconSource = headerAction.icon
            }

            var title: CharSequence? = headerAction.title
            var subtitle = headerAction.subtitle
            val hasTitle = target.featureType == SmartspaceTarget.FeatureType.FEATURE_WEATHER ||
                !title.isNullOrEmpty()
            val hasSubtitle = !subtitle.isNullOrEmpty()
            if (!hasTitle) {
                title = subtitle
            }
            val contentDescription = headerAction.contentDescription
            setTitle(title, contentDescription, hasTitle != hasSubtitle)
            if (!hasTitle || !hasSubtitle) {
                subtitle = null
            }
            setSubtitle(subtitle, headerAction.contentDescription)
            updateIconTint()
        }

        if (baseAction != null && baseActionIconSubtitleView != null) {
            val icon = BcSmartSpaceUtil.getIconDrawable(baseAction.icon, context)
                ?.let { DoubleShadowIconDrawable(it, context) }
            val iconView = baseActionIconSubtitleView!!
            if (icon != null) {
                icon.setTintList(null)
                iconView.text = baseAction.subtitle
                iconView.setCompoundDrawablesRelative(icon, null, null, null)
                iconView.isVisible = true
                BcSmartSpaceUtil.setOnClickListener(iconView, baseAction, null, "BcSmartspaceCard")
                setFormattedContentDescription(iconView, baseAction.subtitle, baseAction.contentDescription)
            } else {
                iconView.isInvisible = true
                iconView.setOnClickListener(null)
                iconView.contentDescription = null
            }
        }

        setGlanceButtons(target.glanceButtons) // Fold

        dateView?.let {
            val calendarAction = SmartspaceAction(
                id = headerAction?.id ?: baseAction?.id ?: UUID.randomUUID().toString(),
                title = "unusedTitle",
                intent = BcSmartSpaceUtil.getOpenCalendarIntent(),
            )
            BcSmartSpaceUtil.setOnClickListener(it, calendarAction, null, "BcSmartspaceCard")
        }

        when {
            headerAction.hasIntent -> {
                BcSmartSpaceUtil.setOnClickListener(this, headerAction, null, "BcSmartspaceCard")
            }

            baseAction.hasIntent -> {
                BcSmartSpaceUtil.setOnClickListener(this, baseAction, null, "BcSmartspaceCard")
            }

            else -> {
                BcSmartSpaceUtil.setOnClickListener(this, headerAction, null, "BcSmartspaceCard")
            }
        }
    }

    fun setPrimaryTextColor(textColor: Int) {
        titleTextView?.setTextColor(textColor)
        dateView?.setTextColor(textColor)
        subtitleTextView?.setTextColor(textColor)
        baseActionIconSubtitleView?.setTextColor(textColor)
        iconTintColor = textColor
        updateIconTint()
        // Fold: buttons follow the subtitle's colour (and its shadow, as DoubleShadowTextViews).
        if (glanceTextColor != textColor) {
            glanceTextColor = textColor
            glanceButtonsGroup?.let { group -> (0 until group.childCount).forEach { styleGlanceButton(group.getChildAt(it) as TextView) } }
        }
    }

    // Fold: small outlined buttons from a posted card. Rebuilt only when they change, so
    // same-card updates don't relayout. Taps on them never reach the card's own tap.
    private fun setGlanceButtons(buttons: List<GlanceButton>) {
        val group = glanceButtonsGroup ?: return
        if (buttons == glanceButtons && group.childCount == buttons.size) return
        glanceButtons = buttons
        group.removeAllViews()
        val gap = resources.getDimensionPixelSize(R.dimen.glance_button_gap)
        buttons.forEachIndexed { i, button ->
            val view = LayoutInflater.from(context).inflate(R.layout.glance_button, group, false) as TextView
            view.text = button.label
            view.contentDescription = button.label
            (view.layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart = if (i == 0) 0 else gap
            styleGlanceButton(view)
            view.setOnClickListener { GlanceButtons.press(it.context, button) }
            group.addView(view)
        }
        group.isVisible = buttons.isNotEmpty()
        requestLayout()
    }

    private fun styleGlanceButton(view: TextView) {
        val color = glanceTextColor
        // Slightly lower emphasis than the subtitle.
        view.setTextColor(ColorUtils.setAlphaComponent(color, (Color.alpha(color) * 0.9f).toInt()))
        val radius = resources.getDimension(R.dimen.glance_button_corner_radius)
        val pill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.TRANSPARENT)
            setStroke(
                resources.getDimensionPixelSize(R.dimen.glance_button_stroke),
                ColorUtils.setAlphaComponent(color, (Color.alpha(color) * 0.4f).toInt()),
            )
        }
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(Color.WHITE)
        }
        val ripple = ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 0x33))
        view.background = RippleDrawable(ripple, pill, mask)
    }

    // Fold: the buttons are 28dp tall; widen what a finger can hit to 48dp around each.
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val group = glanceButtonsGroup
        if (group == null || !group.isVisible || group.childCount == 0) {
            if (touchDelegate is GlanceButtonsTouchDelegate) touchDelegate = null
            return
        }
        val target = resources.getDimensionPixelSize(R.dimen.glance_button_touch_target)
        val areas = (0 until group.childCount).map { i ->
            val child = group.getChildAt(i)
            val rect = Rect()
            child.getDrawingRect(rect)
            offsetDescendantRectToMyCoords(child, rect)
            val growY = ((target - rect.height()) / 2).coerceAtLeast(0)
            val growX = ((target - rect.width()) / 2).coerceAtLeast(0)
            rect.inset(-growX, -growY)
            TouchDelegate(rect, child)
        }
        touchDelegate = GlanceButtonsTouchDelegate(areas, this)
    }

    /** One TouchDelegate per button; a view takes only one, so this forwards to each in turn. */
    private class GlanceButtonsTouchDelegate(
        private val delegates: List<TouchDelegate>,
        view: View,
    ) : TouchDelegate(Rect(), view) {
        private var active: TouchDelegate? = null

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                active = delegates.firstOrNull { it.onTouchEvent(event) }
                return active != null
            }
            val delegate = active ?: return false
            val handled = delegate.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) active = null
            return handled
        }
    }

    fun setTitle(title: CharSequence?, contentDescription: CharSequence?, hasIcon: Boolean) {
        val titleView = titleTextView ?: return
        val isRTL = Locale.getDefault().layoutDirection == View.LAYOUT_DIRECTION_RTL
        titleView.textAlignment = if (isRTL) TEXT_ALIGNMENT_TEXT_END else TEXT_ALIGNMENT_TEXT_START
        // Fold: only touch the text when it changed, so same-card updates don't relayout.
        if (!TextUtils.equals(titleView.text, title)) titleView.text = title
        titleView.setCompoundDrawablesRelative(
            if (hasIcon) iconDrawable else null,
            null,
            null,
            null,
        )
        // Fold: the fitted one-line title (2-row Glance) ellipsizes at the end
        titleView.ellipsize = if (!tall && target.featureType == SmartspaceTarget.FeatureType.FEATURE_CALENDAR &&
            Locale.ENGLISH.language == context.resources.configuration.locale.language
        ) {
            TextUtils.TruncateAt.MIDDLE
        } else {
            TextUtils.TruncateAt.END
        }
        if (hasIcon) {
            setFormattedContentDescription(titleView, title, contentDescription)
        }
    }

    private fun setSubtitle(subtitle: CharSequence?, charSequence2: CharSequence?) {
        val subtitleView = subtitleTextView ?: return
        // Fold: only touch the text when it changed, so same-card updates don't relayout.
        if (!TextUtils.equals(subtitleView.text, subtitle)) subtitleView.text = subtitle
        // Fold: Pixel shows the temperature beside the date at its medium size (16sp), larger
        // than other subtitles (14sp).
        // Fold: larger again in the 2-row Glance
        val isWeather = target.featureType == SmartspaceTarget.FeatureType.FEATURE_WEATHER
        val subtitleSize = when {
            tall && isWeather -> R.dimen.glance_tall_weather_text_size
            tall -> R.dimen.glance_tall_subtitle_size
            isWeather -> R.dimen.glance_weather_text_size
            else -> R.dimen.enhanced_smartspace_subtitle_size
        }
        val subtitlePx = resources.getDimension(subtitleSize)
        if (subtitleView.textSize != subtitlePx) subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_PX, subtitlePx)
        subtitleTextView!!.setCompoundDrawablesRelative(
            if (subtitle.isNullOrEmpty()) null else iconDrawable,
            null,
            null,
            null,
        )
        // Fold: one subtitle line in the 2-row Glance (fixed block height)
        subtitleTextView!!.maxLines = if (!tall && target.featureType == SmartspaceTarget.FeatureType.FEATURE_TIPS && !usePageIndicatorUi) 2 else 1
        setFormattedContentDescription(subtitleTextView!!, subtitle, charSequence2)
    }

    // Fold: Icon has no equals(); compare what it points at.
    private fun isSameIcon(a: Icon?, b: Icon?): Boolean {
        if (a === b) return true
        if (a == null || b == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        if (a.type != b.type) return false
        return when (a.type) {
            Icon.TYPE_RESOURCE -> a.resPackage == b.resPackage && a.resId == b.resId
            Icon.TYPE_URI, Icon.TYPE_URI_ADAPTIVE_BITMAP -> a.uri == b.uri
            // Bitmap icons can't be compared through the public API, so they reload as before.
            else -> false
        }
    }

    private fun setFormattedContentDescription(
        textView: TextView,
        title: CharSequence?,
        contentDescription: CharSequence?,
    ) {
        textView.contentDescription = when {
            title.isNullOrEmpty() -> contentDescription

            !contentDescription.isNullOrEmpty() -> context.getString(
                R.string.generic_smartspace_concatenated_desc,
                contentDescription,
                title,
            )

            else -> title
        }
    }

    private fun updateIconTint() {
        val icon = iconDrawable ?: return
        when (target.featureType) {
            SmartspaceTarget.FeatureType.FEATURE_WEATHER -> icon.setTintList(null)
            else -> icon.setTint(iconTintColor)
        }
    }
}
