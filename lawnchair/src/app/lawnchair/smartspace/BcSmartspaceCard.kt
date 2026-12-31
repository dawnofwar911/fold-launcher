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
import app.lawnchair.preferences.PreferenceChangeListener
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceBoldView
import app.lawnchair.smartspace.glance.GlanceButton
import app.lawnchair.smartspace.glance.GlanceButtons
import app.lawnchair.smartspace.glance.GlanceCountdown
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppCards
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

    // Fold: the 2-row Glance's bold layout (see setTall), shown in place of the 1-row content
    private var tall = false
    private var reserveButtons = false
    private var tallBottomInset = 0
    private var bottomPadding = 0
    private var bold: GlanceBoldView? = null
    private var legacyVisibility: IntArray? = null
    private var boldTargetId: String? = null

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
        extrasGroup?.let {
            dndImageView = it.findViewById(R.id.dnd_icon)
            nextAlarmImageView = it.findViewById(R.id.alarm_icon)
            nextAlarmTextView = it.findViewById(R.id.alarm_text)
        }
    }

    /**
     * Fold: lays the card out for a Glance 2 grid rows tall: the bold layout ([GlanceBoldView]:
     * eyebrow, big headline, supporting line, progress, visual and buttons) replaces the 1-row
     * content, which stays as it was for the 1-row Glance. The block is the same height on every
     * card and centred in the space above the page dots, so nothing moves when the cards change.
     */
    fun setTall(tall: Boolean) {
        if (this.tall == tall) return
        this.tall = tall
        gravity = if (tall) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.TOP or Gravity.START
        updateTallPadding()
        if (tall) {
            val block = bold ?: (LayoutInflater.from(context).inflate(R.layout.glance_bold_block, this, false) as GlanceBoldView)
                .also {
                    addView(it, 0)
                    bold = it
                }
            if (legacyVisibility == null) {
                legacyVisibility = IntArray(childCount - 1) { getChildAt(it + 1).visibility }
            }
            for (i in 1 until childCount) getChildAt(i).visibility = View.GONE
            block.visibility = View.VISIBLE
            block.setReserveButtons(reserveButtons)
            block.setPlate(useGlassPlate(), drawn = !hostPlate)
            if (iconTintColor != 0) block.setTextColor(iconTintColor)
        } else {
            bold?.visibility = View.GONE
            legacyVisibility?.let { saved ->
                for (i in 1 until childCount) saved.getOrNull(i - 1)?.let { getChildAt(i).visibility = it }
            }
            boldTargetId = null
        }
        if (::target.isInitialized) setSmartspaceTarget(target, usePageIndicatorUi)
        requestLayout()
    }

    /**
     * Fold: a soft plate behind the 2-row Glance, only when the user turns on "Glance background
     * plate" in At a Glance settings (it showed as a visible edge when it came on by itself with
     * Glass and blur for widgets).
     */
    private val platePrefListener = PreferenceChangeListener {
        // Settings change it while the launcher sits behind them: apply it on the card's thread.
        post { if (tall) bold?.setPlate(useGlassPlate(), drawn = !hostPlate) }
    }

    /**
     * Origami: the wide Glance draws one plate behind the whole Glance (both panels of the inner
     * screen); the card keeps the plate's spacing but doesn't draw its own.
     */
    private var hostPlate = false

    fun setHostPlate(host: Boolean) {
        if (hostPlate == host) return
        hostPlate = host
        if (tall) bold?.setPlate(useGlassPlate(), drawn = !host)
    }

    // Origami: the 1-row ticking timer title (see setSmartspaceTarget)
    private class TickTitle(
        val format: String,
        val endsAt: Long,
        val plainTitle: CharSequence,
        val contentDescription: CharSequence?,
        val hasIcon: Boolean,
    )

    private var tickTitle: TickTitle? = null

    private val titleTicker = Runnable {
        val t = tickTitle ?: return@Runnable
        val now = System.currentTimeMillis()
        val text = GlanceCountdown.title(t.format, t.endsAt, now)
        if (text == null) {
            tickTitle = null
            setTitle(t.plainTitle, t.contentDescription, t.hasIcon)
        } else {
            setTitle(text, t.contentDescription, t.hasIcon)
            scheduleTitleTick()
        }
    }

    private fun scheduleTitleTick() {
        val t = tickTitle ?: return
        removeCallbacks(titleTicker)
        if (isAttachedToWindow) postDelayed(titleTicker, GlanceCountdown.nextTickDelay(t.endsAt, System.currentTimeMillis()))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (tickTitle != null) post(titleTicker)
        PreferenceManager.getInstance(context).glanceBoldPlate.addListener(platePrefListener)
        PreferenceManager.getInstance(context).glanceBoldPlateFrosted.addListener(platePrefListener)
        // Changed while this card was detached (another page, a rebuilt Glance).
        if (tall) bold?.setPlate(useGlassPlate(), drawn = !hostPlate)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(titleTicker)
        PreferenceManager.getInstance(context).glanceBoldPlate.removeListener(platePrefListener)
        PreferenceManager.getInstance(context).glanceBoldPlateFrosted.removeListener(platePrefListener)
        super.onDetachedFromWindow()
    }

    private fun useGlassPlate(): Boolean = try {
        PreferenceManager.getInstance(context).glanceBoldPlate.get()
    } catch (e: Exception) {
        false
    }

    /** Fold: reserve the buttons' row on this card (2-row Glance) because some card has buttons. */
    fun setTallReserveButtons(reserve: Boolean) {
        if (reserveButtons == reserve) return
        reserveButtons = reserve
        bold?.setReserveButtons(reserve)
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
            // Origami: a running timer's 1-row title ticks every second (Enhanced Glance header
            // titleFormat + countdownEndsAt); the 2-row layout counts down in its bold block.
            tickTitle = null
            removeCallbacks(titleTicker)
            if (!tall && hasTitle) {
                val format = headerAction.extras?.getString(EnhancedGlanceAppCards.EXTRA_TITLE_FORMAT)
                val endsAt = headerAction.extras?.takeIf { it.containsKey(EnhancedGlanceAppCards.EXTRA_COUNTDOWN_ENDS_AT) }
                    ?.getLong(EnhancedGlanceAppCards.EXTRA_COUNTDOWN_ENDS_AT)
                GlanceCountdown.title(format, endsAt, System.currentTimeMillis())?.let { ticking ->
                    title = ticking
                    tickTitle = TickTitle(format!!, endsAt!!, headerAction.title, contentDescription, hasTitle != hasSubtitle)
                    scheduleTitleTick()
                }
            }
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
            // Fold: the bold layout's big date opens the calendar too, like Pixel's
            bold?.findViewById<View>(R.id.glance_bold_date)?.let { boldDate ->
                BcSmartSpaceUtil.setOnClickListener(boldDate, calendarAction, null, "BcSmartspaceCard")
            }
        }

        // Fold: the 2-row Glance's bold layout
        val block = bold
        if (tall && block != null) {
            val sameCard = boldTargetId == target.id
            boldTargetId = target.id
            block.bind(GlanceBold.contentOf(context, target), target.glanceButtons, sameCard)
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
        bold?.setTextColor(textColor) // Fold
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
        val group = if (tall) bold?.buttonsGroup else glanceButtonsGroup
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
        // Fold: a ticking timer's digits keep one width (the 1-row title doesn't shimmy), and an
        // unchanged icon isn't set again (that relaid the title out every second)
        val features = if (target.featureType == SmartspaceTarget.FeatureType.FEATURE_TIMER) "tnum" else null
        if (titleView.fontFeatureSettings != features) titleView.fontFeatureSettings = features
        val titleIcon = if (hasIcon) iconDrawable else null
        if (titleView.compoundDrawablesRelative[0] !== titleIcon) {
            titleView.setCompoundDrawablesRelative(titleIcon, null, null, null)
        }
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
        // Fold: only when it changed, so a same-card update doesn't relayout the subtitle
        val subtitleIcon = if (subtitle.isNullOrEmpty()) null else iconDrawable
        if (subtitleView.compoundDrawablesRelative[0] !== subtitleIcon) {
            subtitleView.setCompoundDrawablesRelative(subtitleIcon, null, null, null)
        }
        // Fold: one subtitle line in the 2-row Glance (fixed block height)
        val subtitleLines = if (!tall && target.featureType == SmartspaceTarget.FeatureType.FEATURE_TIPS && !usePageIndicatorUi) 2 else 1
        if (subtitleView.maxLines != subtitleLines) subtitleView.maxLines = subtitleLines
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
