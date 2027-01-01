package app.lawnchair.smartspace

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.viewpager.widget.ViewPager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import app.lawnchair.smartspace.glance.wide.GlanceHostSpace
import app.lawnchair.smartspace.glance.wide.GlanceWideModel
import app.lawnchair.smartspace.glance.wide.GlanceWidePanelView
import app.lawnchair.smartspace.glance.wide.GlanceWideSwipe
import app.lawnchair.smartspace.glance.wide.GlanceWideTilesView
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.smartspace.provider.SmartspaceProvider
import app.lawnchair.util.repeatOnAttached
import com.android.app.animation.Interpolators
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R
import com.android.launcher3.ShortcutAndWidgetContainer
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.util.Themes
import dev.dawnofwar911.core.protocol.GlanceWide
import androidx.core.view.isVisible
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

class BcSmartspaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    var previewMode: Boolean = false,
) : FrameLayout(context, attrs) {

    private val provider = SmartspaceProvider.INSTANCE.get(context)

    private lateinit var viewPager: ViewPager
    private lateinit var indicator: PageIndicator
    private val adapter = CardPagerAdapter(context)
    private var scrollState = ViewPager.SCROLL_STATE_IDLE
    private var pendingTargets: List<SmartspaceTarget>? = null
    private var runningAnimation: Animator? = null

    // Fold: laid out for a 2-row Glance (bigger title, subtitle and buttons stacked, centred)
    private var tall = false

    // Origami: glance-wide v1 (docs/contracts/glance-wide-v1.md). On the unfolded inner screen the
    // Glance follows Enhanced Glance's wide layout: the card in front (the pager, unchanged), its
    // detail panel beside it and tiles for the next cards. Origami only decides the size.
    private var wideFeed: GlanceWideModel.Feed? = null
    private var wideVersion = 0
    private var wideOn = true
    private var wideDecision = GlanceWideModel.Decision(GlanceWideModel.Kind.NONE, "not measured")
    private var wideActive = false
    private var wideBroken = false
    private var wideLogged: String? = null
    private var wideDetail: GlanceWideModel.Detail? = null
    private var wideTiles: List<SmartspaceTarget> = emptyList()
    private var shownTargets: List<SmartspaceTarget> = emptyList()
    private var panelView: GlanceWidePanelView? = null

    // Origami: one background plate behind the whole wide Glance (both panels of the inner
    // screen), instead of each card's plate behind its own half ("Glance background plate", soft
    // or frosted glass). Rebuilt when the look changes ([plateLook]).
    private var plateView: View? = null
    private var plateLook: Pair<Boolean, Int>? = null
    private val plateListener = app.lawnchair.preferences.PreferenceChangeListener {
        post {
            plateLook = null
            // The small cards follow this screen's backdrop (GlanceWideTileLook)
            if (wideActive) bindWide()
            requestLayout()
        }
    }
    private var tilesView: GlanceWideTilesView? = null
    private var pagerLpDefault: FrameLayout.LayoutParams? = null
    private var indicatorLpDefault: FrameLayout.LayoutParams? = null
    private var rightPaddingDefault = -1
    private val wideTextColor by lazy { Themes.getAttrColor(context, R.attr.workspaceTextColor) }

    override fun onFinishInflate() {
        super.onFinishInflate()
        viewPager = findViewById<ViewPager>(R.id.smartspace_card_pager)!!
        viewPager.isSaveEnabled = false
        indicator = findViewById<PageIndicator>(R.id.smartspace_page_indicator)!!

        viewPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int,
            ) {
                indicator.setPageOffset(position, positionOffset)
                if (wideActive) followSwipe(position, positionOffset)
            }

            override fun onPageSelected(position: Int) {
                // Origami: the card in front is kept across a fold; wide: its panel and tiles follow
                shownTargets.getOrNull(position)?.let { rememberFront(it.id) }
                // Wide: mid-swipe the panel and tiles follow the pager ([followSwipe]); a jump
                // with no swipe (a tap on the dots settles here too) binds at once
                if (wideActive && scrollState == ViewPager.SCROLL_STATE_IDLE) {
                    bindWide()
                    requestLayout()
                }
            }

            override fun onPageScrollStateChanged(state: Int) {
                scrollState = state
                if (state == 0 && wideActive) {
                    // Settled: the panel and tiles show the card in front, still
                    resetSwipeFollow()
                    if (wideFront != viewPager.currentItem) {
                        bindWide()
                        requestLayout()
                    }
                }
                if (state == 0) {
                    pendingTargets?.let {
                        pendingTargets = null
                        onSmartspaceTargetsUpdate(it)
                    }
                }
            }
        })

        (viewPager.layoutParams as? FrameLayout.LayoutParams)?.let { pagerLpDefault = FrameLayout.LayoutParams(it) }
        (indicator.layoutParams as? FrameLayout.LayoutParams)?.let { indicatorLpDefault = FrameLayout.LayoutParams(it) }
        // Origami: glance-wide, a tap on the dots shows the next card (tiles open their own cards)
        indicator.setOnClickListener {
            val count = adapter.count
            if (wideActive && count > 1) viewPager.setCurrentItem((viewPager.currentItem + 1) % count, true)
        }
        indicator.isClickable = false

        val targets = if (previewMode) provider.previewTargets else provider.targets
        repeatOnAttached {
            viewPager.adapter = adapter
            targets
                .onEach(::onSmartspaceTargetsUpdate)
                .launchIn(this)
            if (!previewMode) {
                val client = EnhancedGlanceAppClient.get(context)
                combine(
                    client.wide,
                    client.providerVersionFlow,
                    PreferenceManager2.getInstance(context).glanceWideInner.get(),
                ) { feed, version, on -> Triple(feed, version, on) }
                    .onEach { (feed, version, on) ->
                        wideFeed = feed
                        wideVersion = version
                        // EG-only hosting setting (EgGlanceGating): never wide while EG isn't the source
                        wideOn = app.lawnchair.smartspace.glance.app.EgGlanceGating.hostValue(
                            app.lawnchair.smartspace.glance.app.EgGlanceState.isActive(context), on, false,
                        )
                        if (feed != null && wideOn) ensureWideViews()
                        requestLayout()
                    }
                    .launchIn(this)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val smartspaceHeight =
            context.resources.getDimensionPixelSize(R.dimen.enhanced_smartspace_height)
        // Origami: glance-wide; anything that goes wrong there falls back to the usual card
        val wide = try {
            measureWide(widthMeasureSpec, heightMeasureSpec, smartspaceHeight)
        } catch (e: RuntimeException) {
            android.util.Log.w(WIDE_TAG, "wide: drawing failed, back to the usual card", e)
            wideBroken = true
            false
        }
        if (wide) return
        if (wideActive) leaveWide()
        // Fold: a Glance 2 rows tall fills them, Pixel-style, instead of a 1-row card plus space
        val wantTall = MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            height >= (smartspaceHeight * TALL_MIN_HEIGHT_FACTOR).roundToInt() &&
            glanceRowSpan() >= 2
        if (wantTall != tall) {
            tall = wantTall
            adapter.setTall(wantTall)
            applyTallChrome(wantTall)
        }
        val pagerLp = viewPager.layoutParams
        val pagerHeight = if (tall) height else smartspaceHeight
        if (pagerLp.height != pagerHeight) pagerLp.height = pagerHeight
        if (tall) {
            // Fold: the cards keep the dots' height free under their block, so block + dots are
            // centred together in the 2 rows
            measureChild(indicator, widthMeasureSpec, makeMeasureSpec(height, MeasureSpec.AT_MOST))
            adapter.setTallBottomInset(if (indicator.isVisible) indicator.measuredHeight else 0)
            super.onMeasure(widthMeasureSpec, makeMeasureSpec(height, EXACTLY))
            scaleX = 1f
            scaleY = 1f
            return
        }
        if (height <= 0 || height >= smartspaceHeight) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            scaleX = 1f
            scaleY = 1f
            return
        }

        val scale = height.toFloat() / smartspaceHeight.toFloat()
        val width = (MeasureSpec.getSize(widthMeasureSpec).toFloat() / scale).roundToInt()
        super.onMeasure(
            makeMeasureSpec(width, EXACTLY),
            makeMeasureSpec(smartspaceHeight, EXACTLY),
        )
        scaleX = scale
        scaleY = scale
        pivotX = 0f
        pivotY = smartspaceHeight.toFloat() / 2f
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        alignToWorkspaceGrid()
        reportSpace()
        // Fold: 2-row Glance: the dots sit just under the card's block, not at the very bottom
        if (!tall || !indicator.isVisible) return
        val card = adapter.getCardAtPosition(viewPager.currentItem) ?: return
        val block = card.getChildAt(0) ?: return
        val bold = block as? app.lawnchair.smartspace.glance.GlanceBoldView
        if (bold != null && bold.isVisible && bold.dotsInside) {
            // Origami: plate on: the dots sit inside the plate's bottom-left, in line with the
            // card's text and as far above the plate's bottom as the text is below its top. The
            // wide Glance's one plate ([plateView]) spans every box, so they go to its bottom.
            val textLeft = viewPager.left + viewPager.paddingLeft + card.paddingLeft + bold.left + bold.paddingLeft
            val blockBottom = viewPager.top + card.top + bold.bottom
            val plateBottom = plateView?.takeIf { wideActive && it.isVisible }?.bottom?.coerceAtLeast(blockBottom) ?: blockBottom
            val top = (plateBottom - bold.plateInset - indicator.measuredHeight).coerceAtLeast(0)
            val left = textLeft - indicator.paddingLeft
            indicator.layout(left, top, left + indicator.measuredWidth, top + indicator.measuredHeight)
            return
        }
        val indicatorTop = viewPager.top + card.top + block.bottom
        indicator.layout(indicator.left, indicatorTop, indicator.right, indicatorTop + indicator.measuredHeight)
    }

    // Fold: original indicator paddings, restored when leaving the 2-row Glance
    private var indicatorPaddingTop = -1
    private var indicatorPaddingBottom = -1

    /**
     * Fold: 2-row Glance chrome: cards change with a shared-axis drift and fade (no text running
     * off the edge while paging), the dots are condensed to 5 like Pixel's and sit close under the block.
     */
    private fun applyTallChrome(tall: Boolean) {
        if (indicatorPaddingTop < 0) {
            indicatorPaddingTop = indicator.paddingTop
            indicatorPaddingBottom = indicator.paddingBottom
        }
        indicator.setPadding(
            indicator.paddingLeft,
            if (tall) resources.getDimensionPixelSize(R.dimen.glance_tall_indicator_gap) else indicatorPaddingTop,
            indicator.paddingRight,
            if (tall) 0 else indicatorPaddingBottom,
        )
        indicator.maxVisibleDots = if (tall) TALL_MAX_VISIBLE_DOTS else 0
        if (tall) {
            // Fold: Material shared axis (X) between cards: the outgoing card drifts a short way
            // and fades out by the halfway point, the incoming one drifts in from the other side.
            val travel = resources.getDimension(R.dimen.glance_bold_page_travel)
            viewPager.setPageTransformer(false) { page, position ->
                val p = position.coerceIn(-1f, 1f)
                page.alpha = (1f - abs(p) * TALL_PAGE_FADE).coerceIn(0f, 1f)
                page.translationX = if (abs(position) >= 1f) 0f else -p * page.width + p * 2f * travel
            }
        } else {
            viewPager.setPageTransformer(false, null)
            for (i in 0 until viewPager.childCount) {
                viewPager.getChildAt(i).alpha = 1f
                viewPager.getChildAt(i).translationX = 0f
            }
            adapter.setTallBottomInset(0)
        }
    }

    /**
     * Fold: how many grid rows this Glance spans: its cell's span in the workspace grid (pinned,
     * or the "Move anywhere" widget), or the Glance height when it floats above every page.
     */
    private fun glanceRowSpan(): Int {
        if (previewMode) return 1
        var view: View = this
        while (true) {
            val parent = view.parent as? View
                ?: return if (GlancePlacement.usesOverlay(context)) GlancePlacement.rows(context) else 1
            if (parent is ShortcutAndWidgetContainer) {
                return (view.layoutParams as? CellLayoutLayoutParams)?.cellVSpan ?: 1
            }
            view = parent
        }
    }

    // Fold: like Pixel, start the text where the app icons below start (the icon's left edge
    // inside its cell), whatever padding the host widget/container adds around us.
    private fun alignToWorkspaceGrid() {
        if (previewMode || layoutDirection == LAYOUT_DIRECTION_RTL) return
        var offset = 0
        var view: View = this
        while (true) {
            val parent = view.parent as? View ?: return
            if (parent is ShortcutAndWidgetContainer) break
            offset += view.left
            view = parent
        }
        val dp = InvariantDeviceProfile.INSTANCE.get(context).getDeviceProfile(context)
        val iconInset = (dp.cellWidthPx - dp.iconSizePx) / 2
        if (iconInset <= 0) return
        val scale = scaleX.takeIf { it > 0f } ?: 1f
        val start = ((iconInset - offset) / scale).roundToInt().coerceAtLeast(0)
        // Origami: glance-wide spans the grid from the first icon's edge to the last icon's
        val end = if (wideActive) start else paddingRight
        if (paddingLeft != start || paddingRight != end) {
            setPadding(start, paddingTop, end, paddingBottom)
        }
    }

    override fun setOnLongClickListener(l: OnLongClickListener?) {
        viewPager.setOnLongClickListener(l)
    }

    private fun onSmartspaceTargetsUpdate(targets: List<SmartspaceTarget>) {
        if (adapter.count > 1 && scrollState != ViewPager.SCROLL_STATE_IDLE) {
            pendingTargets = targets
            return
        }

        // Origami: cards that come with an authoritative order (the Enhanced Glance app's rank) keep
        // it exactly; everything else is ordered by score as before.
        val sortedTargets = if (targets.isNotEmpty() && targets.all { it.rank != null }) {
            targets.sortedBy { it.rank }.toMutableList()
        } else {
            targets.sortedByDescending { it.score }.toMutableList()
        }
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val currentItem = viewPager.currentItem
        val index = if (isRtl) adapter.count - currentItem else currentItem
        if (isRtl) {
            sortedTargets.reverse()
        }

        val oldCard = adapter.getCardAtPosition(currentItem)
        val fresh = adapter.count == 0
        adapter.setTargets(sortedTargets)
        shownTargets = sortedTargets.toList()
        val count = adapter.count
        if (isRtl) {
            viewPager.setCurrentItem((count - index).coerceIn(0 until count), false)
        }
        indicator.setNumPages(targets.size)
        oldCard?.let { animateSmartspaceUpdate(it) }
        adapter.notifyDataSetChanged()
        // Origami: a new Glance view (the other screen after a fold) shows the card that was in front
        if (fresh && !isRtl) rememberedIndex(shownTargets)?.let { viewPager.setCurrentItem(it, false) }
        if (wideActive || wideDecision.kind != GlanceWideModel.Kind.NONE) {
            bindWide()
            requestLayout()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Origami: one swipe for the whole wide Glance ([GlanceWideSwipe], video 18163). The pager is
    // only the card's box; a sideways swipe that starts on the panel, the tiles or the plate is
    // taken from them once it passes the touch slop and handed to the pager, so the whole width
    // pages the cards. Taps on panel rows and tiles still reach them; up/down is left to home.

    private val swipeSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var swipeDown: MotionEvent? = null
    private var swipeWatching = false
    private var swipePaging = false
    private var swipeFromCard = 0
    private var swipeTarget = GlanceWideSwipe.Target.GAP

    /** What is under the finger, topmost first, as drawn (FrameLayout draws later children on top). */
    private fun targetAt(ev: MotionEvent): GlanceWideSwipe.Target {
        val x = ev.x + scrollX
        val y = ev.y + scrollY
        fun box(v: View?, t: GlanceWideSwipe.Target): GlanceWideSwipe.Box? {
            if (v == null || !v.isVisible || v.width <= 0 || v.height <= 0) return null
            return GlanceWideSwipe.Box(t, v.left + v.translationX, v.top + v.translationY, v.right + v.translationX, v.bottom + v.translationY)
        }
        val boxes = listOfNotNull(
            box(indicator.takeIf { it.isClickable }, GlanceWideSwipe.Target.DOTS),
            box(tilesView, GlanceWideSwipe.Target.TILE),
            box(panelView, GlanceWideSwipe.Target.PANEL),
            box(viewPager, GlanceWideSwipe.Target.CARD),
            box(plateView, GlanceWideSwipe.Target.PLATE),
        )
        return GlanceWideSwipe.targetAt(x, y, boxes)
    }

    private fun swipeLog(line: String) = android.util.Log.i(WIDE_TAG, line)

    /** The event in the pager's own coordinates (it is a sibling of the panel and tiles). */
    private fun forwardToPager(ev: MotionEvent) {
        val copy = MotionEvent.obtain(ev)
        copy.offsetLocation(scrollX - viewPager.left - viewPager.translationX, scrollY - viewPager.top - viewPager.translationY)
        try {
            viewPager.onTouchEvent(copy)
        } finally {
            copy.recycle()
        }
    }

    private fun endWideSwipe() {
        swipeDown?.recycle()
        swipeDown = null
        swipeWatching = false
        swipePaging = false
    }

    /** A watched touch went down: remember it and say what is under the finger. */
    private fun startWideSwipe(ev: MotionEvent) {
        endWideSwipe()
        if (!wideActive || previewMode) return
        swipeTarget = targetAt(ev)
        val tracked = GlanceWideSwipe.shouldTrack(wideActive, previewMode, adapter.count, swipeTarget)
        if (tracked) {
            swipeDown = MotionEvent.obtain(ev)
            swipeWatching = true
            swipeFromCard = viewPager.currentItem
        }
        // The "taken by" part is filled in once the children have had the down (onTouchEvent)
        if (!tracked) swipeLog(GlanceWideSwipe.downLine(swipeTarget, false, adapter.count, null))
    }

    /**
     * One move of a watched touch: true when it just became a card swipe and was handed to the
     * pager. [path] says which way the events reach us, for the log.
     */
    private fun trackWideSwipe(ev: MotionEvent, path: String): Boolean {
        val down = swipeDown ?: run {
            endWideSwipe()
            return false
        }
        val dx = ev.x - down.x
        val dy = ev.y - down.y
        val d = resources.displayMetrics.density
        return when (GlanceWideSwipe.decide(dx, dy, swipeSlop, adapter.count)) {
            GlanceWideSwipe.Decision.PAGE -> {
                swipeWatching = false
                swipePaging = true
                // The pager never saw this touch go down: replay it, then the move
                forwardToPager(down)
                forwardToPager(ev)
                parent?.requestDisallowInterceptTouchEvent(true)
                swipeLog(GlanceWideSwipe.decisionLine(GlanceWideSwipe.Decision.PAGE, dx / d, dy / d, path))
                true
            }
            GlanceWideSwipe.Decision.RELEASE -> {
                swipeLog(GlanceWideSwipe.decisionLine(GlanceWideSwipe.Decision.RELEASE, dx / d, dy / d, path))
                endWideSwipe()
                false
            }
            GlanceWideSwipe.Decision.PENDING -> false
        }
    }

    private fun finishWideSwipe(ev: MotionEvent) {
        if (swipeWatching || swipePaging) {
            swipeLog(
                GlanceWideSwipe.endLine(
                    paged = swipePaging,
                    cancelled = ev.actionMasked == MotionEvent.ACTION_CANCEL,
                    fromCard = swipeFromCard,
                    toCard = viewPager.currentItem,
                ),
            )
        }
        endWideSwipe()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        try {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> startWideSwipe(ev)
                // Reached only while a child (a tile, the dots) is the touch target
                MotionEvent.ACTION_MOVE -> if (swipeWatching && trackWideSwipe(ev, "from a ${swipeTarget.label}")) {
                    // This event is consumed by the intercept and not sent again; the rest come
                    // to onTouchEvent
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!swipePaging) finishWideSwipe(ev)
            }
        } catch (e: Exception) {
            // Never let the hand-off break home's touch; the swipe just doesn't page
            android.util.Log.w(WIDE_TAG, "glance swipe: hand-off failed", e)
            endWideSwipe()
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(ev)
        // A watched down a child took (a tile, the dots): the intercept sees the rest of the swipe
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && swipeWatching && swipeDownVia == null) {
            swipeDownVia = "child"
            swipeLog(GlanceWideSwipe.downLine(swipeTarget, true, adapter.count, "child"))
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) swipeDownVia = null
        return handled
    }

    // Who took the current watched down ("glance" when onTouchEvent claimed it), for the log only
    private var swipeDownVia: String? = null

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        try {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                // No child took it (the panel, the plate, a gap): claim it, or the container
                // becomes the touch target and the swipe never comes back here (build 430)
                val claim = GlanceWideSwipe.claimDown(swipeWatching, childTookDown = false)
                if (claim) {
                    swipeDownVia = "glance"
                    swipeLog(GlanceWideSwipe.downLine(swipeTarget, true, adapter.count, "glance"))
                    return true
                }
                return super.onTouchEvent(ev)
            }
            if (swipeWatching) {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> trackWideSwipe(ev, "on the ${swipeTarget.label}")
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finishWideSwipe(ev)
                }
                return true
            }
            if (!swipePaging) return super.onTouchEvent(ev)
            forwardToPager(ev)
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) finishWideSwipe(ev)
        } catch (e: Exception) {
            android.util.Log.w(WIDE_TAG, "glance swipe: hand-off failed", e)
            endWideSwipe()
        }
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Origami: glance-wide v1

    /** The space this Glance draws in, as the contract reports it (inside the icon insets). */
    private fun spaceFor(width: Int, height: Int): GlanceWideModel.Space {
        val metrics = resources.displayMetrics
        val d = metrics.density
        val inner = resources.configuration.smallestScreenWidthDp >= 600
        val dp = InvariantDeviceProfile.INSTANCE.get(context).getDeviceProfile(context)
        return GlanceWideModel.Space(
            surface = if (inner) GlanceWide.SURFACE_INNER else GlanceWide.SURFACE_COVER,
            active = true,
            widthDp = (width - 2 * paddingLeft).coerceAtLeast(0) / d,
            heightDp = (height - paddingTop - paddingBottom).coerceAtLeast(0) / d,
            rows = glanceRowSpan(),
            // Origami: the grid columns the Glance spans (both panels' when it is full width)
            columns = if (dp.cellWidthPx > 0) {
                maxOf(1, Math.round(width.toFloat() / dp.cellWidthPx))
            } else {
                dp.inv.numColumns
            },
            cellWidthDp = dp.cellWidthPx / d,
            cellHeightDp = dp.cellHeightPx / d,
            densityDpi = metrics.densityDpi,
            fontScale = resources.configuration.fontScale,
            posture = if (inner) GlanceWide.POSTURE_UNFOLDED else GlanceWide.POSTURE_FOLDED,
            displayId = display?.displayId ?: 0,
        )
    }

    private fun reportSpace() {
        if (previewMode || !isAttachedToWindow || width <= 0 || height <= 0) return
        if (layoutDirection == LAYOUT_DIRECTION_RTL) return
        GlanceHostSpace.report(context, spaceFor(width, height))
    }

    private fun wideDecide(width: Int, height: Int, heightMode: Int, smartspaceHeight: Int): GlanceWideModel.Decision {
        fun none(reason: String) = GlanceWideModel.Decision(GlanceWideModel.Kind.NONE, reason)
        if (previewMode) return none("preview")
        if (wideBroken) return none("broken")
        if (layoutDirection == LAYOUT_DIRECTION_RTL) return none("right to left")
        if (heightMode == MeasureSpec.UNSPECIFIED || height < smartspaceHeight) return none("too short")
        if (shownTargets.isEmpty() || shownTargets.any { it.rank == null }) return none("not the app's cards")
        return GlanceWideModel.decide(wideOn, wideVersion, wideFeed, spaceFor(width, height))
    }

    private fun logWide(d: GlanceWideModel.Decision) {
        // Settings' preview Glance never draws wide; its "none (preview)" says nothing about home
        if (previewMode) return
        val line = "${d.kind.name.lowercase()} (${d.reason})" +
            if (d.kind != GlanceWideModel.Kind.NONE) ", ${wideTiles.size} tiles, panel ${wideDetail?.javaClass?.simpleName ?: "none"}" else ""
        if (line == wideLogged) return
        wideLogged = line
        android.util.Log.i(WIDE_TAG, "wide: $line")
    }

    // Origami: the card the wide panel and tiles were last bound for (see [followSwipe])
    private var wideFront = -1

    /**
     * Origami: the wide Glance's right half (detail panel and tiles) moves with the swipe as the
     * card on the left does (its page transformer): the outgoing card's half drifts the same way
     * and fades out by the halfway point, then the incoming card's half drifts in from the same
     * side and fades in, so both halves change together in one transition.
     */
    private fun followSwipe(position: Int, offset: Float) {
        val count = shownTargets.size
        if (count == 0) return
        val incoming = offset >= 0.5f
        val front = (if (incoming) position + 1 else position).coerceIn(0, count - 1)
        if (front != wideFront) {
            val before = (wideDetail != null) to wideTiles.size
            bindWide(front)
            // Only when the boxes change (a card with or without a panel); otherwise no relayout
            if (((wideDetail != null) to wideTiles.size) != before) requestLayout()
        }
        // Page-relative position as the transformer sees it: -offset for the outgoing card,
        // 1 - offset for the incoming one
        val p = if (incoming) 1f - offset else -offset
        val alpha = (1f - abs(p) * TALL_PAGE_FADE).coerceIn(0f, 1f)
        val drift = if (tall) p * 2f * resources.getDimension(R.dimen.glance_bold_page_travel) else 0f
        for (v in listOfNotNull(panelView, tilesView)) {
            v.alpha = alpha
            v.translationX = drift
        }
    }

    private fun resetSwipeFollow() {
        for (v in listOfNotNull(panelView, tilesView)) {
            v.alpha = 1f
            v.translationX = 0f
        }
    }

    /** The panel and tile views, made once (outside a layout pass when the app sends a wide payload). */
    private fun ensureWideViews() {
        if (previewMode) return
        if (plateView == null) {
            // Behind everything else (index 0): the one plate of the wide Glance
            plateView = View(context).also {
                it.isVisible = false
                it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                addView(it, 0, FrameLayout.LayoutParams(0, 0))
            }
        }
        if (panelView == null) {
            panelView = GlanceWidePanelView(context).also {
                it.isVisible = false
                addView(it, FrameLayout.LayoutParams(0, 0))
            }
        }
        if (tilesView == null) {
            tilesView = GlanceWideTilesView(context).also {
                it.isVisible = false
                addView(it, FrameLayout.LayoutParams(0, 0))
            }
        }
    }

    /** The panel and tiles for the card in front, from the last decision. */
    private fun bindWide(frontIndex: Int = viewPager.currentItem) {
        try {
            val d = wideDecision
            if (d.kind == GlanceWideModel.Kind.NONE || shownTargets.isEmpty()) {
                wideDetail = null
                wideTiles = emptyList()
                panelView?.isVisible = false
                tilesView?.isVisible = false
                return
            }
            val front = frontIndex.coerceIn(0, shownTargets.size - 1)
            wideFront = front
            val target = shownTargets[front]
            wideDetail = GlanceWideModel.capped(target.wide?.detail, d.room)
            val idx = GlanceWideModel.tiles(
                ids = shownTargets.map { it.id },
                pinned = shownTargets.map { it.wide?.pinned ?: false },
                override = target.wide?.tileIds.orEmpty(),
                front = front,
                count = d.tileCount,
                mode = d.tileMode,
            )
            wideTiles = idx.map { shownTargets[it] }
            ensureWideViews()
            val panel = panelView ?: return
            val look = wideTileLook()
            panel.bind(wideDetail, wideTextColor, look)
            panel.isVisible = wideDetail != null
            val tiles = tilesView ?: return
            tiles.setTiles(wideTiles, wideTextColor, look)
            tiles.isVisible = wideTiles.isNotEmpty()
            logWide(d)
        } catch (e: RuntimeException) {
            android.util.Log.w(WIDE_TAG, "wide: binding failed, back to the usual card", e)
            wideBroken = true
            wideDecision = GlanceWideModel.Decision(GlanceWideModel.Kind.NONE, "broken")
            panelView?.isVisible = false
            tilesView?.isVisible = false
        }
    }

    /** Lays the Glance out wide; false when it is drawn as the usual card. */
    private fun measureWide(widthMeasureSpec: Int, heightMeasureSpec: Int, smartspaceHeight: Int): Boolean {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val decision = wideDecide(width, height, MeasureSpec.getMode(heightMeasureSpec), smartspaceHeight)
        if (decision != wideDecision) {
            wideDecision = decision
            bindWide()
        }
        logWide(decision)
        if (decision.kind == GlanceWideModel.Kind.NONE) return false
        if (!wideActive) {
            wideActive = true
            indicator.isClickable = true
            if (rightPaddingDefault < 0) rightPaddingDefault = paddingRight
            if (paddingRight != paddingLeft) setPadding(paddingLeft, paddingTop, paddingLeft, paddingBottom)
        }
        scaleX = 1f
        scaleY = 1f
        val contentW = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val contentH = (height - paddingTop - paddingBottom).coerceAtLeast(0)
        val gap = resources.getDimensionPixelSize(R.dimen.glance_wide_gap)
        val g = GlanceWideModel.geometry(decision.kind, contentW, contentH, gap, decision.heroShare, wideTiles.size, wideDetail != null)
        val card = g.card

        val wantTall = card.height >= (smartspaceHeight * TALL_MIN_HEIGHT_FACTOR).roundToInt() && glanceRowSpan() >= 2
        if (wantTall != tall) {
            tall = wantTall
            adapter.setTall(wantTall)
            applyTallChrome(wantTall)
        }
        val pagerHeight = if (tall) card.height else min(smartspaceHeight, card.height)
        (viewPager.layoutParams as FrameLayout.LayoutParams).apply {
            this.width = card.width
            this.height = pagerHeight
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            leftMargin = card.left
            topMargin = card.top + (card.height - pagerHeight) / 2
        }
        measureChild(indicator, makeMeasureSpec(card.width, MeasureSpec.AT_MOST), makeMeasureSpec(card.height, MeasureSpec.AT_MOST))
        (indicator.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            leftMargin = card.left
            topMargin = (card.bottom - indicator.measuredHeight).coerceAtLeast(card.top)
        }
        adapter.setTallBottomInset(if (tall && indicator.isVisible) indicator.measuredHeight else 0)
        panelView?.let { p ->
            val box = g.detail
            p.isVisible = box != null && wideDetail != null
            (p.layoutParams as FrameLayout.LayoutParams).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                this.width = box?.width ?: 0
                this.height = box?.height ?: 0
                leftMargin = box?.left ?: 0
                topMargin = box?.top ?: 0
            }
        }
        tilesView?.let { t ->
            val boxes = g.tiles
            t.isVisible = boxes.isNotEmpty()
            val x = boxes.minOfOrNull { it.left } ?: 0
            val y = boxes.minOfOrNull { it.top } ?: 0
            t.setBoxes(boxes, x, y)
            (t.layoutParams as FrameLayout.LayoutParams).apply {
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
                this.width = (boxes.maxOfOrNull { it.right } ?: 0) - x
                this.height = (boxes.maxOfOrNull { it.bottom } ?: 0) - y
                leftMargin = x
                topMargin = y
            }
        }
        layoutWidePlate(g)
        super.onMeasure(widthMeasureSpec, makeMeasureSpec(height, EXACTLY))
        return true
    }

    /** Back to the usual card: the pager and dots as inflated, no panel or tiles. */
    private fun leaveWide() {
        wideActive = false
        resetSwipeFollow()
        wideFront = -1
        indicator.isClickable = false
        pagerLpDefault?.let { def ->
            (viewPager.layoutParams as FrameLayout.LayoutParams).apply {
                width = def.width
                gravity = def.gravity
                leftMargin = def.leftMargin
                topMargin = def.topMargin
            }
        }
        indicatorLpDefault?.let { def -> indicator.layoutParams = FrameLayout.LayoutParams(def) }
        panelView?.isVisible = false
        tilesView?.isVisible = false
        plateView?.isVisible = false
        adapter.setHostPlate(false)
        if (rightPaddingDefault >= 0 && paddingRight != rightPaddingDefault) setPadding(paddingLeft, paddingTop, rightPaddingDefault, paddingBottom)
        android.util.Log.i(WIDE_TAG, "wide: back to the usual card (${wideDecision.reason})")
    }

    private fun rememberFront(id: String) {
        val first = shownTargets.firstOrNull() ?: return
        if (first.rank == null) return
        WideFront.viewed = id
        WideFront.front = first.id
        WideFront.at = System.currentTimeMillis()
    }

    /** The card that was in front on the other screen, while the app's own front card is the same. */
    private fun rememberedIndex(targets: List<SmartspaceTarget>): Int? {
        val viewed = WideFront.viewed ?: return null
        if (System.currentTimeMillis() - WideFront.at > FRONT_MEMORY_MS) return null
        if (targets.firstOrNull()?.id != WideFront.front) return null
        return targets.indexOfFirst { it.id == viewed }.takeIf { it > 0 }
    }

    /** Origami: the card in front, shared by every Glance view (cover and inner screen). */
    private object WideFront {
        var viewed: String? = null
        var front: String? = null
        var at = 0L
    }

    // Fold: Pixel-style hand-off when the front card is replaced (e.g. weather -> timer).
    // The old content fades out drifting up a little while the new content fades in from
    // slightly below, instead of the full-height slide. Same-card text updates (a ticking
    // timer) are rebound in place by CardPagerAdapter and never reach here.
    private fun animateSmartspaceUpdate(oldCard: BcSmartspaceCard) {
        if (oldCard.parent != null) return
        // Fold: a newer update finishes the running hand-off at once rather than being dropped.
        runningAnimation?.end()
        // Fold: respect reduced motion (animator duration scale 0) and skip work off screen.
        if (!ValueAnimator.areAnimatorsEnabled() || !isShown || viewPager.width == 0) {
            resetPagerTransform()
            return
        }

        val animParent = viewPager.parent as ViewGroup
        oldCard.measure(makeMeasureSpec(viewPager.width, EXACTLY), makeMeasureSpec(viewPager.height, EXACTLY))
        oldCard.layout(viewPager.left, viewPager.top, viewPager.right, viewPager.bottom)
        val shift = resources.getDimension(R.dimen.glance_transition_shift)

        val fadeOut = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(oldCard, View.TRANSLATION_Y, 0f, -shift),
                ObjectAnimator.ofFloat(oldCard, View.ALPHA, 1f, 0f),
            )
            duration = TRANSITION_OUT_MS
            interpolator = Interpolators.EMPHASIZED_ACCELERATE
        }
        val fadeIn = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(viewPager, View.TRANSLATION_Y, shift, 0f),
                ObjectAnimator.ofFloat(viewPager, View.ALPHA, 0f, 1f),
            )
            startDelay = TRANSITION_IN_DELAY_MS
            duration = TRANSITION_IN_MS
            interpolator = Interpolators.EMPHASIZED_DECELERATE
        }
        // Hide the incoming page until its fade starts, so the two never overlap at full alpha.
        viewPager.alpha = 0f
        viewPager.translationY = shift

        val animator = AnimatorSet()
        animator.playTogether(fadeOut, fadeIn)
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationStart(animation: Animator) {
                animParent.overlay.add(oldCard)
            }

            override fun onAnimationEnd(animation: Animator) {
                animParent.overlay.remove(oldCard)
                oldCard.alpha = 1f
                oldCard.translationY = 0f
                resetPagerTransform()
                runningAnimation = null
            }
        })
        runningAnimation = animator
        animator.start()
    }

    private fun resetPagerTransform() {
        viewPager.alpha = 1f
        viewPager.translationY = 0f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!previewMode) {
            val prefs = app.lawnchair.preferences.PreferenceManager.getInstance(context)
            prefs.glanceBoldPlate.addListener(plateListener)
            prefs.glanceBoldPlateFrosted.addListener(plateListener)
            plateLook = null
        }
    }

    override fun onDetachedFromWindow() {
        // Fold: never leave the pager half faded if the view goes away mid hand-off.
        runningAnimation?.end()
        endWideSwipe()
        if (!previewMode) {
            val prefs = app.lawnchair.preferences.PreferenceManager.getInstance(context)
            prefs.glanceBoldPlate.removeListener(plateListener)
            prefs.glanceBoldPlateFrosted.removeListener(plateListener)
        }
        super.onDetachedFromWindow()
    }

    /** Whether the wide Glance draws its one plate: the plate setting on, the Glance 2+ rows. */
    private fun widePlateWanted(): Boolean = !previewMode && glanceRowSpan() >= 2 && runCatching {
        app.lawnchair.preferences.PreferenceManager.getInstance(context).glanceBoldPlate.get()
    }.getOrDefault(false)

    /**
     * Origami: the small cards follow this screen's backdrop (GlanceWideTileLook): their own
     * frosted glass only with Background plate and Frosted glass on and no one plate drawn behind
     * (that one is then the only blurred layer, build 332); a light tint, no blur, with the plate on
     * otherwise; no background at all with Background plate off (text only, like the top text area).
     * Before 1 Jan 2027 they drew the widgets' glass even with Frosted glass off.
     */
    private fun wideTileLook(): app.lawnchair.smartspace.glance.wide.GlanceWideTileLook.Look {
        val prefs = runCatching { app.lawnchair.preferences.PreferenceManager.getInstance(context) }.getOrNull()
            ?: return app.lawnchair.smartspace.glance.wide.GlanceWideTileLook.Look.NONE
        val plate = runCatching { prefs.glanceBoldPlate.get() }.getOrDefault(false)
        val frosted = runCatching { prefs.glanceBoldPlateFrosted.get() }.getOrDefault(false)
        return app.lawnchair.smartspace.glance.wide.GlanceWideTileLook.look(plate, frosted, widePlateWanted())
    }

    /** Lays the one plate behind every box of the wide Glance [g] (card, panel and tiles). */
    private fun layoutWidePlate(g: GlanceWideModel.Geometry) {
        val view = plateView
        val wanted = view != null && widePlateWanted()
        adapter.setHostPlate(wanted)
        if (view == null || !wanted) {
            view?.isVisible = false
            return
        }
        val boxes = listOfNotNull(g.card, g.detail.takeIf { wideDetail != null }) + g.tiles
        val left = boxes.minOf { it.left }
        val top = boxes.minOf { it.top }
        val right = boxes.maxOf { it.right }
        val bottom = boxes.maxOf { it.bottom }
        val frosted = runCatching { app.lawnchair.preferences.PreferenceManager.getInstance(context).glanceBoldPlateFrosted.get() }.getOrDefault(false)
        val look = frosted to wideTextColor
        if (look != plateLook) {
            plateLook = look
            view.background = app.lawnchair.smartspace.glance.GlanceBoldView.plateDrawable(context, wideTextColor, underGlass = true)
        }
        view.isVisible = true
        (view.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            width = right - left
            height = bottom - top
            leftMargin = left
            topMargin = top
        }
    }

    private companion object {
        const val WIDE_TAG = "FoldGlance"

        // Origami: how long the card you paged to stays in front across a fold
        const val FRONT_MEMORY_MS = 10 * 60_000L

        // Fold: emphasized motion, ~350 ms end to end (out 150 ms, in 250 ms from 100 ms).
        const val TRANSITION_OUT_MS = 150L
        const val TRANSITION_IN_DELAY_MS = 100L
        const val TRANSITION_IN_MS = 250L

        // Fold: the height (x the 1-row card's) from which a 2-row Glance uses the tall layout
        const val TALL_MIN_HEIGHT_FACTOR = 1.3f

        // Fold: 2-row Glance: dots shown at most (Pixel's condensed indicator), and how fast a
        // sliding card fades (fully gone at 1 / TALL_PAGE_FADE of the way across)
        // Fold: one pip per card up to 10, so the active pip shows the real position; past that
        // a window that only slides between the ends (the active pip reaches the first/last pip).
        const val TALL_MAX_VISIBLE_DOTS = 10
        const val TALL_PAGE_FADE = 2f
    }
}
