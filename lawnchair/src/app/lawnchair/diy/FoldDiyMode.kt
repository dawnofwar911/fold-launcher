package app.lawnchair.diy

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.lawnchair.preferences.PreferenceManager
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.Themes
import com.android.launcher3.views.BaseDragLayer
import java.lang.ref.WeakReference

/**
 * Origami: DIY Home - a replica of Good Lock Home Up's "DIY Home" editor on the free canvas.
 *
 * Entered from the home screen's long-press menu, the "DIY Home" button at the top right of the
 * home screen edit mode (long-press menu → Edit, or pinch in), or "DIY Home" in an app's,
 * folder's or widget's long-press popup (which also selects it). Entering switches the grid to the
 * precision used last in DIY (Free, 24 x 24 sub-cells per cell, by default) and saves a copy of
 * the layout first ([FoldLayoutBackup]).
 *
 * While it is on, every item shows a dashed outline; taps select ([FoldDiySelection]), drags move,
 * handles and two fingers scale and turn ([FoldDiyTouch]); nothing launches. The floating
 * joystick ([FoldDiyJoystick]) nudges, locks, removes, groups, matches sizes and changes layers;
 * the bottom toolbar has Sticker, Arrange (align, align to the page, distribute, tidy, reset size
 * and rotation), Group, Remove, Undo, Redo, "⋯" (precision Free/2x/3x/4x, Snap, Grid) and Done.
 */
object FoldDiyMode {

    private const val PREFS = "fold_diy_mode"
    private const val KEY_EXPLAINED = "explained_home"
    private const val KEY_SNAP = "snap"
    private const val KEY_GRID = "grid"
    private const val KEY_PRECISION = "precision"
    private const val UNDO_DELAY_MS = 900L

    private var launcherRef: WeakReference<Launcher>? = null
    private var bar: View? = null
    private var joystick: FoldDiyJoystick? = null
    private var overlay: FoldDiyOverlay? = null
    private var panel: View? = null
    private var panelKind = 0
    private var panelSticker: Int? = null

    private const val PANEL_ARRANGE = 1
    private const val PANEL_MORE = 2
    private const val PANEL_STICKER = 3

    /** DIY mode is on in [activity]. */
    @JvmStatic
    fun isActive(activity: Any?): Boolean {
        val l = launcherRef?.get() ?: return false
        return activity === l && bar?.isAttachedToWindow == true
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** DIY's Snap toggle (on by default). */
    @JvmStatic
    fun snapOn(context: Context): Boolean = prefs(context).getBoolean(KEY_SNAP, true)

    /** DIY's Grid toggle: whether the dot grid is drawn (off by default in DIY Home). */
    @JvmStatic
    fun showGrid(context: Context): Boolean = prefs(context).getBoolean(KEY_GRID, false)

    /** The "DIY Home" item of the home screen's long-press menu. */
    @JvmStatic
    fun onMenuItemClick(v: View): Boolean {
        enter(Launcher.getLauncher(v.context))
        return true
    }

    /** "DIY Home" from an item's long-press popup: enters and selects that item. */
    @JvmStatic
    fun enterAndSelect(launcher: Launcher, view: View) {
        val id = (view.tag as? ItemInfo)?.id ?: return
        AbstractFloatingView.closeAllOpenViews(launcher)
        enter(launcher)
        val select = Runnable {
            if (!isActive(launcher)) return@Runnable
            val v = FoldDiyItems.viewFor(launcher, id) ?: return@Runnable
            if (FoldDiyItems.pageOf(v)?.isFoldFreeCanvas == true) FoldDiySelection.selectOnly(v)
        }
        launcher.dragLayer.post(select)
        // After a precision change the grid is rebuilt and the views bound again
        launcher.dragLayer.postDelayed(select, UNDO_DELAY_MS + 300L)
    }

    @JvmStatic
    fun enter(launcher: Launcher) {
        if (isActive(launcher)) return
        if (!launcher.isInState(com.android.launcher3.LauncherState.NORMAL)) {
            launcher.stateManager.goToState(com.android.launcher3.LauncherState.NORMAL, false)
        }
        val prefs = PreferenceManager.getInstance(launcher)
        val current = prefs.foldFineGrid.get()
        val wasOff = current < FineGrid.MIN && current != FineGrid.FREE
        val wanted = prefs(launcher).getInt(KEY_PRECISION, FineGrid.FREE)
            .let { if (FineGrid.isPrecision(it)) it else FineGrid.FREE }
        prefs.foldFineGridLast.set(wanted)
        // Fold: a copy of the layout from before DIY (Settings → Layout → Restore layout from
        // before DIY), queued on the model thread ahead of the grid rebuild below
        FoldLayoutBackup.saveAsync(launcher, "enter DIY mode")
        if (current != wanted) prefs.foldFineGrid.set(wanted) // rebuilds the grid; the loader converts
        launcherRef = WeakReference(launcher)
        FoldDiyUndo.clear()
        FoldDiyUndo.hidden.clear()
        FoldDiyUndo.onChanged = { updateBar(launcher) }
        FoldDiySelection.clear()
        FoldDiySelection.onChanged = { onSelectionChanged() }
        showChrome(launcher)
        refreshPages(launcher)
        if (wasOff) {
            // After the grid has been rebuilt, so the rebind doesn't close it.
            launcher.dragLayer.postDelayed({
                if (!isActive(launcher)) return@postDelayed
                hint(
                    launcher,
                    launcher.getString(R.string.fold_diy_mode_grid_on_free),
                    actionLabel = launcher.getString(R.string.undo),
                    durationMs = 5000L,
                ) {
                    prefs.foldFineGrid.set(FineGrid.OFF)
                    exit(launcher)
                }
            }, UNDO_DELAY_MS)
        }
    }

    @JvmStatic
    fun exit(launcher: Launcher) {
        FoldIconResizeFrame.dismiss()
        // Fold: an open widget resize frame commits its size now, while the page is still a
        // free canvas, so the size set in DIY mode is the one kept after Done
        AbstractFloatingView.closeOpenViews(launcher, false, AbstractFloatingView.TYPE_WIDGET_RESIZE_FRAME)
        FoldDiyUndo.commitRemovals(launcher)
        FoldDiySelection.clear()
        FoldDiySelection.onChanged = null
        closePanels()
        hideHint()
        bar?.let { (it.parent as? ViewGroup)?.removeView(it) }
        joystick?.let { (it.parent as? ViewGroup)?.removeView(it) }
        overlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        bar = null
        joystick = null
        overlay = null
        launcherRef = null
        FoldDiyUndo.onChanged = null
        FoldDiyUndo.clear()
        refreshPages(launcher)
        // Origami: pages DIY left empty (removals, items moved to other pages) go away
        launcher.workspace?.foldScheduleStripEmptyPages("DIY done")
    }

    /** DIY mode tap on an item that reached the click handler: select it. Returns true if handled. */
    @JvmStatic
    fun onItemClick(launcher: Launcher, v: View): Boolean {
        if (!isActive(launcher)) return false
        if (!FoldDiyItems.isDesktopItem(v)) return false
        if (FoldDiyItems.pageOf(v)?.isFoldFreeCanvas != true) return false
        FoldDiySelection.toggle(v)
        return true
    }

    /** The selection changed: joystick and toolbar follow. */
    @JvmStatic
    fun onSelectionChanged() {
        joystick?.update()
        val l = launcherRef?.get() ?: return
        updateBar(l)
        // The Sticker panel's action row follows the selected sticker
        if (panelKind == PANEL_STICKER && FoldStickers.selectedStickerId() != panelSticker) {
            closePanels()
            togglePanel(l, PANEL_STICKER)
        }
    }

    /** The selection moved or changed size (layer arrows depend on overlaps). */
    @JvmStatic
    fun onSelectionMoved() {
        joystick?.update()
    }

    private fun setPrecision(launcher: Launcher, n: Int) {
        val prefs = PreferenceManager.getInstance(launcher)
        prefs(launcher).edit().putInt(KEY_PRECISION, n).apply()
        prefs.foldFineGridLast.set(n)
        if (prefs.foldFineGrid.get() != n) {
            FoldIconResizeFrame.dismiss()
            // Removed items go now: the rebind would show them again
            FoldDiyUndo.commitRemovals(launcher)
            FoldDiySelection.clear()
            FoldDiyUndo.clear() // positions change scale with the grid
            prefs.foldFineGrid.set(n)
        }
        updateBar(launcher)
        launcher.dragLayer.postDelayed({ refreshPages(launcher) }, UNDO_DELAY_MS)
    }

    private fun refreshPages(launcher: Launcher) {
        val workspace = launcher.workspace ?: return
        for (i in 0 until workspace.childCount) {
            (workspace.getChildAt(i) as? CellLayout)?.let {
                it.foldResetTempCoords() // Fold: every item back on its own cell
                it.foldSyncFreeCanvas()
                it.invalidate()
            }
        }
    }

    // ---- Touch routing ----

    private val tmpRect = Rect()

    /** Whether drag layer point ([x], [y]) is on DIY Home's own controls. */
    @JvmStatic
    fun chromeHit(x: Float, y: Float): Boolean {
        val l = launcherRef?.get() ?: return false
        val dl = l.dragLayer
        fun solid(v: View?): Boolean {
            if (v == null || !v.isShown) return false
            dl.getDescendantRectRelativeToSelf(v, tmpRect)
            return tmpRect.contains(x.toInt(), y.toInt())
        }
        if (solid(bar) || solid(panel) || solid(hintView)) return true
        val j = joystick ?: return false
        for (i in 0 until j.childCount) {
            val c = j.getChildAt(i)
            if (c.visibility == View.VISIBLE && solid(c)) return true
        }
        return false
    }

    // ---- Hints (above the toolbar, never under it) ----

    private var hintView: View? = null
    private val hideHintRunnable = Runnable { hideHint() }

    /**
     * A DIY hint or a button's name: a pill 12 dp above the toolbar (and any open panel), centred
     * over [anchor] when it is a toolbar or panel button, or 12 dp above [anchor] when it is a
     * joystick button; drawn above the bar. With [action], tapping the pill runs it.
     */
    @JvmStatic
    @JvmOverloads
    fun hint(
        launcher: Launcher,
        text: CharSequence,
        anchor: View? = null,
        actionLabel: String? = null,
        durationMs: Long = 2200L,
        action: (() -> Unit)? = null,
    ) {
        hideHint()
        val dl = launcher.dragLayer
        val pill = TextView(launcher).apply {
            this.text = if (actionLabel != null) "$text  ·  $actionLabel" else text
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(16f), dp(9f), dp(16f), dp(9f))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                setColor(Color.WHITE)
            }
            elevation = dp(12f).toFloat()
            isClickable = true
            setOnClickListener {
                hideHint()
                action?.invoke()
            }
        }
        val maxW = (dl.width - dp(32f)).coerceAtLeast(dp(120f))
        pill.measure(
            View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val w = pill.measuredWidth
        val h = pill.measuredHeight
        val gap = dp(12f)
        var top = dl.height - dp(80f)
        bar?.takeIf { it.isShown }?.let { dl.getDescendantRectRelativeToSelf(it, tmpRect); top = tmpRect.top }
        panel?.takeIf { it.isShown }?.let { dl.getDescendantRectRelativeToSelf(it, tmpRect); top = minOf(top, tmpRect.top) }
        var cx = dl.width / 2
        var y = top - gap - h
        if (anchor != null && anchor.isShown) {
            dl.getDescendantRectRelativeToSelf(anchor, tmpRect)
            cx = tmpRect.centerX()
            if (joystick?.let { j -> anchor.parent === j } == true) y = tmpRect.top - gap - h
        }
        val lp = BaseDragLayer.LayoutParams(w, h).apply {
            customPosition = true
            x = (cx - w / 2).coerceIn(dp(16f), (dl.width - dp(16f) - w).coerceAtLeast(dp(16f)))
            this.y = y.coerceAtLeast(dp(16f))
        }
        dl.addView(pill, lp)
        pill.alpha = 0f
        pill.animate().alpha(1f).setDuration(120L).start()
        hintView = pill
        dl.postDelayed(hideHintRunnable, durationMs)
    }

    @JvmStatic
    fun hideHint() {
        val v = hintView ?: return
        hintView = null
        v.removeCallbacks(hideHintRunnable)
        (v.parent as? View)?.removeCallbacks(hideHintRunnable)
        (v.parent as? ViewGroup)?.removeView(v)
    }

    @JvmStatic
    fun closePanels() {
        panel?.let { (it.parent as? ViewGroup)?.removeView(it) }
        panel = null
        panelKind = 0
    }

    // ---- The bottom toolbar ----

    private const val TAG_UNDO = "undo"
    private const val TAG_REDO = "redo"
    private const val TAG_GROUP = "group"
    private const val TAG_SNAP = "snap"
    private const val TAG_GRID = "grid"

    private fun dp(v: Float) = Utilities.dpToPx(v)

    private fun iconButton(ctx: Context, glyph: Int, desc: Int, onClick: (View) -> Unit): ImageView =
        ImageView(ctx).apply {
            setImageDrawable(FoldDiyIcons(glyph, Color.WHITE))
            val pad = dp(10f)
            setPadding(pad, pad, pad, pad)
            contentDescription = ctx.getString(desc)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
            }
            isClickable = true
            setOnClickListener { onClick(it) }
            setOnLongClickListener {
                // like a tooltip: the button's name
                hint(Launcher.getLauncher(ctx), contentDescription.toString(), anchor = it)
                true
            }
        }

    /** Redraws the outline layer (selection or items changed). */
    @JvmStatic
    fun invalidateOverlay() {
        overlay?.invalidate()
    }

    private fun showChrome(launcher: Launcher) {
        bar?.let { (it.parent as? ViewGroup)?.removeView(it) }
        joystick?.let { (it.parent as? ViewGroup)?.removeView(it) }
        overlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        // The outline layer first, so the toolbar, joystick, panels and hints draw above it
        overlay = FoldDiyOverlay(launcher).also {
            val olp = BaseDragLayer.LayoutParams(0, 0).apply {
                customPosition = true
                x = 0
                y = 0
                width = launcher.dragLayer.width.coerceAtLeast(1)
                height = launcher.dragLayer.height.coerceAtLeast(1)
            }
            launcher.dragLayer.addView(it, olp)
            launcher.dragLayer.post {
                (it.layoutParams as? BaseDragLayer.LayoutParams)?.let { p ->
                    p.width = launcher.dragLayer.width
                    p.height = launcher.dragLayer.height
                    it.requestLayout()
                }
            }
        }
        val ctx: Context = launcher
        val accent = Themes.getColorAccent(ctx)
        val size = dp(44f)

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        }
        fun add(v: View) = row.addView(v, LinearLayout.LayoutParams(size, size))
        if (FoldStickers.AVAILABLE) {
            add(iconButton(ctx, FoldDiyIcons.STICKER, R.string.fold_diy_sticker) { togglePanel(launcher, PANEL_STICKER) })
        }
        add(iconButton(ctx, FoldDiyIcons.ARRANGE, R.string.fold_diy_arrange) { togglePanel(launcher, PANEL_ARRANGE) })
        add(iconButton(ctx, FoldDiyIcons.GROUP, R.string.fold_diy_group) { FoldDiyOps.toggleGroup(launcher) }.apply { tag = TAG_GROUP })
        add(iconButton(ctx, FoldDiyIcons.DELETE, R.string.fold_diy_delete) { FoldDiyOps.remove(launcher) })
        add(
            iconButton(ctx, FoldDiyIcons.UNDO, R.string.undo) {
                if (!FoldDiyUndo.undo(launcher)) hint(launcher, launcher.getString(R.string.fold_diy_nothing_to_undo), anchor = it)
                onSelectionChanged()
            }.apply { tag = TAG_UNDO },
        )
        add(
            iconButton(ctx, FoldDiyIcons.REDO, R.string.fold_diy_redo) {
                if (!FoldDiyUndo.redo(launcher)) hint(launcher, launcher.getString(R.string.fold_diy_nothing_to_redo), anchor = it)
                onSelectionChanged()
            }.apply { tag = TAG_REDO },
        )
        add(iconButton(ctx, FoldDiyIcons.MORE, R.string.fold_diy_more) { togglePanel(launcher, PANEL_MORE) })
        row.addView(
            TextView(ctx).apply {
                text = ctx.getString(R.string.fold_diy_mode_done)
                setTextColor(Color.BLACK)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(18f).toFloat()
                    setColor(ColorUtils.blendARGB(accent, Color.WHITE, 0.55f))
                }
                setOnClickListener { exit(launcher) }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6f)
            },
        )
        val scroller = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            addView(row)
        }
        val wrapper = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(28f).toFloat()
                setColor(0xF0202124.toInt())
            }
            elevation = dp(6f).toFloat()
            isClickable = true // touches on the bar don't reach the workspace
            addView(scroller, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        // The drag layer adds the system bar insets to these margins when the bar is added.
        val lp = BaseDragLayer.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12f)
            leftMargin = dp(8f)
            rightMargin = dp(8f)
        }
        launcher.dragLayer.addView(wrapper, lp)
        bar = wrapper

        joystick = FoldDiyJoystick(launcher).also { it.attach() }

        val sp = prefs(launcher)
        if (!sp.getBoolean(KEY_EXPLAINED, false)) {
            sp.edit().putBoolean(KEY_EXPLAINED, true).apply()
            launcher.dragLayer.postDelayed({
                if (isActive(launcher)) hint(launcher, launcher.getString(R.string.fold_diy_mode_explainer), durationMs = 6000L)
            }, UNDO_DELAY_MS + 400L)
        }
        updateBar(launcher)
    }

    private fun updateBar(launcher: Launcher) {
        val root = bar ?: return
        root.findViewWithTag<View>(TAG_UNDO)?.alpha = if (FoldDiyUndo.canUndo) 1f else 0.4f
        root.findViewWithTag<View>(TAG_REDO)?.alpha = if (FoldDiyUndo.canRedo) 1f else 0.4f
        root.findViewWithTag<ImageView>(TAG_GROUP)?.let {
            val grouped = FoldDiyOps.isGrouped()
            it.setImageDrawable(FoldDiyIcons(if (grouped) FoldDiyIcons.UNGROUP else FoldDiyIcons.GROUP, Color.WHITE))
            it.contentDescription = launcher.getString(if (grouped) R.string.fold_diy_ungroup else R.string.fold_diy_group)
            it.alpha = if (FoldDiySelection.size > 1) 1f else 0.4f
        }
        panel?.let { p ->
            val current = PreferenceManager.getInstance(launcher).foldFineGrid.get()
            FineGrid.PRECISIONS.forEach { n -> p.findViewWithTag<TextView>(n)?.let { styleChip(launcher, it, n == current) } }
            p.findViewWithTag<TextView>(TAG_SNAP)?.let { styleChip(launcher, it, snapOn(launcher)) }
            p.findViewWithTag<TextView>(TAG_GRID)?.let { styleChip(launcher, it, showGrid(launcher)) }
        }
    }

    // ---- Panels above the toolbar ----

    private fun togglePanel(launcher: Launcher, kind: Int) {
        if (panelKind == kind) {
            closePanels()
            return
        }
        closePanels()
        val content = when (kind) {
            PANEL_ARRANGE -> arrangePanel(launcher)
            PANEL_MORE -> morePanel(launcher)
            else -> FoldStickers.pickerPanel(launcher) ?: return
        }
        val card = FrameLayout(launcher).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(20f).toFloat()
                setColor(0xF0202124.toInt())
            }
            elevation = dp(6f).toFloat()
            isClickable = true
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            addView(content)
        }
        val barH = bar?.height ?: dp(56f)
        val lp = BaseDragLayer.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12f) + barH + dp(8f)
            leftMargin = dp(8f)
            rightMargin = dp(8f)
        }
        launcher.dragLayer.addView(card, lp)
        panel = card
        panelKind = kind
        panelSticker = FoldStickers.selectedStickerId()
        updateBar(launcher)
    }

    private fun sectionTitle(ctx: Context, text: Int) = TextView(ctx).apply {
        this.text = ctx.getString(text)
        setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 0xB0))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(dp(4f), dp(6f), 0, dp(2f))
    }

    private fun buttonRow(ctx: Context, vararg buttons: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        buttons.forEach { addView(it, LinearLayout.LayoutParams(dp(42f), dp(42f))) }
    }

    private fun arrangePanel(launcher: Launcher): View {
        val ctx: Context = launcher
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun op(glyph: Int, desc: Int, block: () -> Unit) = iconButton(ctx, glyph, desc) { b ->
            if (FoldDiySelection.isEmpty) {
                hint(launcher, launcher.getString(R.string.fold_diy_select_first), anchor = b)
            } else {
                block()
            }
            onSelectionChanged()
        }
        col.addView(sectionTitle(ctx, R.string.fold_diy_align_title))
        col.addView(
            buttonRow(
                ctx,
                op(FoldDiyIcons.ALIGN_L, R.string.fold_diy_align_left) { FoldDiyOps.align(launcher, FoldDiyOps.ALIGN_LEFT) },
                op(FoldDiyIcons.ALIGN_CH, R.string.fold_diy_align_center_h) { FoldDiyOps.align(launcher, FoldDiyOps.ALIGN_CENTER_H) },
                op(FoldDiyIcons.ALIGN_R, R.string.fold_diy_align_right) { FoldDiyOps.align(launcher, FoldDiyOps.ALIGN_RIGHT) },
                op(FoldDiyIcons.ALIGN_T, R.string.fold_diy_align_top) { FoldDiyOps.align(launcher, FoldDiyOps.ALIGN_TOP) },
                op(FoldDiyIcons.ALIGN_CV, R.string.fold_diy_align_center_v) { FoldDiyOps.align(launcher, FoldDiyOps.ALIGN_CENTER_V) },
                op(FoldDiyIcons.ALIGN_B, R.string.fold_diy_align_bottom) { FoldDiyOps.align(launcher, FoldDiyOps.ALIGN_BOTTOM) },
            ),
        )
        col.addView(sectionTitle(ctx, R.string.fold_diy_canvas_title))
        val regions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        for (r in 0 until 3) {
            val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 3) {
                val i = r * 3 + c
                line.addView(
                    op(FoldDiyIcons.REGION_BASE + i, R.string.fold_diy_canvas_title) { FoldDiyOps.alignToCanvas(launcher, i) }.apply {
                        contentDescription = ctx.getString(R.string.fold_diy_region, i + 1)
                        val pad = dp(5f)
                        setPadding(pad, pad, pad, pad)
                    },
                    LinearLayout.LayoutParams(dp(32f), dp(32f)),
                )
            }
            grid.addView(line)
        }
        regions.addView(grid)
        val spacing = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, 0, 0)
            addView(sectionTitle(ctx, R.string.fold_diy_layout_title))
            addView(
                buttonRow(
                    ctx,
                    op(FoldDiyIcons.DIST_H, R.string.fold_diy_distribute_h) { FoldDiyOps.distribute(launcher, true) },
                    op(FoldDiyIcons.DIST_V, R.string.fold_diy_distribute_v) { FoldDiyOps.distribute(launcher, false) },
                    op(FoldDiyIcons.TIDY, R.string.fold_diy_tidy) { FoldDiyOps.tidy(launcher) },
                ),
            )
            addView(
                buttonRow(
                    ctx,
                    op(FoldDiyIcons.MATCH, R.string.fold_diy_match_size) { FoldDiyOps.matchSize(launcher) },
                    op(FoldDiyIcons.RESET_SIZE, R.string.fold_diy_reset_size) { FoldDiyOps.resetSize(launcher) },
                    op(FoldDiyIcons.RESET_ROT, R.string.fold_diy_reset_rotation) { FoldDiyOps.resetRotation(launcher) },
                ),
            )
        }
        regions.addView(spacing)
        col.addView(regions)
        return col
    }

    private fun chip(ctx: Context, text: String, onClick: () -> Unit) = TextView(ctx).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        minWidth = dp(40f)
        maxLines = 1
        setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        setOnClickListener { onClick() }
    }

    private fun chipLp() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(4f)
        }

    private fun morePanel(launcher: Launcher): View {
        val ctx: Context = launcher
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(sectionTitle(ctx, R.string.fold_diy_precision))
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        FineGrid.PRECISIONS.forEach { n ->
            val label = if (n == FineGrid.FREE) {
                ctx.getString(R.string.fold_fine_grid_precision_free)
            } else {
                ctx.getString(R.string.fold_fine_grid_precision_entry, n)
            }
            row.addView(
                chip(ctx, label) { setPrecision(launcher, n) }.apply {
                    tag = n
                    contentDescription = if (n == FineGrid.FREE) {
                        ctx.getString(R.string.fold_fine_grid_precision_free_description)
                    } else {
                        ctx.getString(R.string.fold_fine_grid_precision_entry_description, n, n)
                    }
                },
                chipLp(),
            )
        }
        col.addView(row)
        val row2 = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }
        row2.addView(
            chip(ctx, ctx.getString(R.string.fold_diy_snap)) {
                prefs(launcher).edit().putBoolean(KEY_SNAP, !snapOn(launcher)).apply()
                updateBar(launcher)
            }.apply { tag = TAG_SNAP },
            chipLp(),
        )
        row2.addView(
            chip(ctx, ctx.getString(R.string.fold_diy_grid)) {
                prefs(launcher).edit().putBoolean(KEY_GRID, !showGrid(launcher)).apply()
                updateBar(launcher)
                refreshPages(launcher)
            }.apply { tag = TAG_GRID },
            chipLp(),
        )
        col.addView(row2)
        return col
    }

    private fun styleChip(launcher: Launcher, chip: TextView, selected: Boolean) {
        val accent = Themes.getColorAccent(launcher)
        chip.setTextColor(if (selected) Color.BLACK else Color.WHITE)
        chip.background = GradientDrawable().apply {
            cornerRadius = Utilities.dpToPx(16f).toFloat()
            if (selected) {
                setColor(ColorUtils.blendARGB(accent, Color.WHITE, 0.55f))
            } else {
                setColor(Color.TRANSPARENT)
                setStroke(Utilities.dpToPx(1f), ColorUtils.setAlphaComponent(Color.WHITE, 0x66))
            }
        }
        chip.isSelected = selected
    }
}
