package app.lawnchair.smartspace

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.viewpager.widget.ViewPager
import app.lawnchair.smartspace.glance.GlancePlacement
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.smartspace.provider.SmartspaceProvider
import app.lawnchair.util.repeatOnAttached
import com.android.app.animation.Interpolators
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.R
import com.android.launcher3.ShortcutAndWidgetContainer
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import androidx.core.view.isVisible
import kotlin.math.abs
import kotlin.math.roundToInt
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
            }

            override fun onPageSelected(position: Int) {
            }

            override fun onPageScrollStateChanged(state: Int) {
                scrollState = state
                if (state == 0) {
                    pendingTargets?.let {
                        pendingTargets = null
                        onSmartspaceTargetsUpdate(it)
                    }
                }
            }
        })

        val targets = if (previewMode) provider.previewTargets else provider.targets
        repeatOnAttached {
            viewPager.adapter = adapter
            targets
                .onEach(::onSmartspaceTargetsUpdate)
                .launchIn(this)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val smartspaceHeight =
            context.resources.getDimensionPixelSize(R.dimen.enhanced_smartspace_height)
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
        // Fold: 2-row Glance: the dots sit just under the card's block, not at the very bottom
        if (!tall || !indicator.isVisible) return
        val card = adapter.getCardAtPosition(viewPager.currentItem) ?: return
        val block = card.getChildAt(0) ?: return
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
                ?: return if (GlancePlacement.isOnEveryPage(context)) GlancePlacement.rows(context) else 1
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
        if (paddingLeft != start) {
            setPadding(start, paddingTop, paddingRight, paddingBottom)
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
        adapter.setTargets(sortedTargets)
        val count = adapter.count
        if (isRtl) {
            viewPager.setCurrentItem((count - index).coerceIn(0 until count), false)
        }
        indicator.setNumPages(targets.size)
        oldCard?.let { animateSmartspaceUpdate(it) }
        adapter.notifyDataSetChanged()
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

    override fun onDetachedFromWindow() {
        // Fold: never leave the pager half faded if the view goes away mid hand-off.
        runningAnimation?.end()
        super.onDetachedFromWindow()
    }

    private companion object {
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
