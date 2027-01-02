package app.lawnchair.smartspace

import android.content.Context
import android.util.SparseArray
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.viewpager.widget.PagerAdapter
import app.lawnchair.smartspace.glance.wide.GlanceWideModel
import app.lawnchair.smartspace.glance.wide.GlanceWidePanelView
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import com.android.launcher3.util.Themes

class CardPagerAdapter(context: Context) : PagerAdapter() {

    private val currentTextColor = Themes.getAttrColor(context, R.attr.workspaceTextColor)
    private val targets = mutableListOf<SmartspaceTarget>()
    private var smartspaceTargets = targets
    private val holders = SparseArray<ViewHolder>()

    // Fold: cards use the 2-row Glance layout
    private var tall = false

    /** Fold: switches every card, and the ones created later, to/from the 2-row Glance layout. */
    fun setTall(tall: Boolean) {
        if (this.tall == tall) return
        this.tall = tall
        for (i in 0 until holders.size()) holders.valueAt(i).card.setTall(tall)
    }

    // Origami: the wide Glance draws the plate behind all of it (BcSmartspaceView)
    private var hostPlate = false

    fun setHostPlate(host: Boolean) {
        if (hostPlate == host) return
        hostPlate = host
        for (i in 0 until holders.size()) holders.valueAt(i).card.setHostPlate(host)
    }

    // Fold: space under each tall card's block for the page dots
    private var tallBottomInset = 0

    /** Fold: keeps [inset] free under the block of every 2-row Glance card (the page dots). */
    fun setTallBottomInset(inset: Int) {
        if (tallBottomInset == inset) return
        tallBottomInset = inset
        for (i in 0 until holders.size()) holders.valueAt(i).card.setTallBottomInset(inset)
    }

    /** Fold: whether any card has buttons, so every 2-row Glance card reserves their row. */
    private fun anyCardHasButtons() = smartspaceTargets.any { it.id !in mediaInPanel && it.glanceButtons.isNotEmpty() }

    // Origami (2 Jan 2027): player cards whose art and buttons the wide Glance draws in its panel
    private var mediaInPanel: Set<String> = emptySet()

    /** Origami: the cards ([ids]) whose art and buttons are drawn in the wide Glance's panel instead. */
    fun setMediaInPanel(ids: Set<String>) {
        if (ids == mediaInPanel) return
        mediaInPanel = ids
        val reserve = anyCardHasButtons()
        for (i in 0 until holders.size()) {
            val holder = holders.valueAt(i)
            holder.card.setTallReserveButtons(reserve)
            holder.card.setMediaInPanel(holder.target.id in ids)
        }
    }

    // Origami (videos 18485/18486): cards whose wide page also holds their detail panel, and the
    // room kept for it (GlancePagerMotion.cardInset)
    private var panelCards: Set<String> = emptySet()
    private var panelInset = 0

    /** Origami: the cards ([ids]) that keep [inset] px free at their end for their wide panel. */
    fun setPanelInset(ids: Set<String>, inset: Int) {
        if (ids == panelCards && inset == panelInset) return
        panelCards = ids
        panelInset = inset
        for (i in 0 until holders.size()) {
            val holder = holders.valueAt(i)
            holder.card.setPanelInset(insetFor(holder.target))
        }
    }

    private fun insetFor(target: SmartspaceTarget) = if (target.id in panelCards) panelInset else 0

    /**
     * Origami (EG PR #69, 2 Jan 2027): how each wide page lays out: the card's height (centred;
     * <= 0 the whole page) and the panel box in page px (GlancePagerMotion.pageBoxes).
     */
    data class WidePage(val cardHeight: Int, val panelLeft: Int, val panelTop: Int, val panelWidth: Int, val panelHeight: Int)

    /** Origami: what the wide Glance shows in a card's panel, and how it binds it. */
    interface WidePanels {
        fun detailFor(target: SmartspaceTarget): GlanceWideModel.Detail?
        fun bindPanel(panel: GlanceWidePanelView, detail: GlanceWideModel.Detail)
    }

    private var widePage: WidePage? = null
    private var widePanels: WidePanels? = null

    /** Origami: every page's card and panel for the wide Glance ([page] null: off the wide Glance). */
    fun setWidePage(page: WidePage?, panels: WidePanels?) {
        if (page == widePage && panels === widePanels) return
        widePage = page
        widePanels = panels
        rebindPanels()
    }

    /** Origami: every page's panel bound again (the wide decision or the cards' panels changed). */
    fun rebindPanels() {
        for (i in 0 until holders.size()) applyWide(holders.valueAt(i))
    }

    /** The card's page laid out for the wide Glance, its own panel bound with it (or hidden). */
    private fun applyWide(holder: ViewHolder) {
        val page = holder.page
        val wide = widePage
        val panels = widePanels
        page.setCardHeight(wide?.cardHeight ?: 0)
        val detail = if (wide != null && panels != null && wide.panelWidth > 0) panels.detailFor(holder.target) else null
        if (wide == null || panels == null || detail == null) {
            page.showPanel(false)
            return
        }
        val panel = page.placePanel(wide.panelLeft, wide.panelTop, wide.panelWidth, wide.panelHeight)
        panel.setPanelHeight(wide.panelHeight)
        panels.bindPanel(panel, detail)
        page.showPanel(true)
    }

    fun setTargets(newTargets: List<SmartspaceTarget>) {
        targets.clear()
        targets.addAll(newTargets)
        // Fold: cards kept in place (not rebound) still follow whether any card has buttons
        val reserve = anyCardHasButtons()
        for (i in 0 until holders.size()) holders.valueAt(i).card.setTallReserveButtons(reserve)
        notifyDataSetChanged()
    }

    override fun instantiateItem(container: ViewGroup, position: Int): ViewHolder {
        val target = smartspaceTargets[position]
        val card = createBaseCard(container, getFeatureType(target))
        card.setHostPlate(hostPlate) // Origami
        card.setTall(tall) // Fold
        card.setTallBottomInset(tallBottomInset) // Fold
        // Origami: the card's page (with its wide panel beside it, one page: GlanceWidePage)
        val page = GlanceWidePage(container.context, card)
        val viewHolder = ViewHolder(position, card, target, page)
        onBindViewHolder(viewHolder)
        container.addView(page)
        holders.put(position, viewHolder)
        return viewHolder
    }

    override fun destroyItem(container: ViewGroup, position: Int, obj: Any) {
        val viewHolder = obj as ViewHolder
        container.removeView(viewHolder.page)
        // The card leaves its page too, so the card hand-off can draw it on its own
        viewHolder.page.releaseCard()
        if (holders[position] == viewHolder) {
            holders.remove(position)
        }
    }

    fun getCardAtPosition(position: Int) = holders[position]?.card

    override fun getItemPosition(obj: Any): Int {
        val viewHolder = obj as ViewHolder
        val target = getTargetAtPosition(viewHolder.position)
        if (viewHolder.target === target) {
            return POSITION_UNCHANGED
        }
        if (target == null ||
            getFeatureType(target) !== getFeatureType(viewHolder.target) ||
            (target.id != viewHolder.target.id && !isSameDateCard(target, viewHolder.target))
        ) {
            return POSITION_NONE
        }
        viewHolder.target = target
        onBindViewHolder(viewHolder)
        return POSITION_UNCHANGED
    }

    // Fold: the date/weather card is one card on Pixel, whichever source fills it (date only
    // while weather loads, then date + weather), so rebind it in place instead of swapping it.
    private fun isSameDateCard(a: SmartspaceTarget, b: SmartspaceTarget) =
        a.featureType == SmartspaceTarget.FeatureType.FEATURE_WEATHER &&
            b.featureType == SmartspaceTarget.FeatureType.FEATURE_WEATHER

    private fun getTargetAtPosition(position: Int): SmartspaceTarget? {
        if (position !in 0 until smartspaceTargets.size) {
            return null
        }
        return smartspaceTargets[position]
    }

    private fun onBindViewHolder(viewHolder: ViewHolder) {
        val target = smartspaceTargets[viewHolder.position]
        val card = viewHolder.card
        card.setTallReserveButtons(anyCardHasButtons()) // Fold
        card.setMediaInPanel(target.id in mediaInPanel, rebind = false) // Origami
        card.setPanelInset(insetFor(target)) // Origami
        card.setSmartspaceTarget(target, smartspaceTargets.size > 1)
        card.setPrimaryTextColor(currentTextColor)
        applyWide(viewHolder) // Origami
    }

    override fun getCount() = smartspaceTargets.size

    override fun isViewFromObject(view: View, obj: Any): Boolean {
        return view === (obj as ViewHolder).page
    }

    private fun createBaseCard(
        container: ViewGroup,
        featureType: SmartspaceTarget.FeatureType,
    ): BcSmartspaceCard {
        val layout = when (featureType) {
            SmartspaceTarget.FeatureType.FEATURE_WEATHER -> R.layout.smartspace_card_date
            else -> R.layout.smartspace_card
        }
        return LayoutInflater.from(container.context)
            .inflate(layout, container, false) as BcSmartspaceCard
    }

    private fun getFeatureType(target: SmartspaceTarget) = target.featureType

    class ViewHolder internal constructor(
        val position: Int,
        val card: BcSmartspaceCard,
        var target: SmartspaceTarget,
        val page: GlanceWidePage,
    )
}
