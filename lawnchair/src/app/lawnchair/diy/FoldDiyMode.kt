package app.lawnchair.diy

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.lawnchair.preferences.PreferenceManager
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.util.Themes
import com.android.launcher3.views.BaseDragLayer
import com.android.launcher3.views.Snackbar
import java.lang.ref.WeakReference

/**
 * Fold Launcher: DIY mode, entered from the home screen's long-press menu - a Good Lock (Home Up)
 * style free canvas.
 *
 * Entering switches the grid to the precision used last in DIY mode, Free (24 x 24 sub-cells per
 * cell, no snapping you can see or feel) by default; with the fine grid off before, Undo turns it
 * back off. While DIY mode is on (and always at Free):
 * - items are placed anywhere, never push each other, and may overlap; the last moved is on top,
 * - dragging and resizing snap to alignment guides ([FoldSnap]) unless Snap is off or a second
 *   finger is held down,
 * - a tap on an app or folder selects it (corner handles to resize it); a pinch resizes it.
 *
 * The bar at the top: precision (Free / 2x / 3x / 4x), Snap on/off, Grid (dots) on/off, Undo (the
 * last [FoldDiyUndo.MAX] moves and resizes) and Done. Done leaves the layout as it is.
 */
object FoldDiyMode {

    private const val PREFS = "fold_diy_mode"
    private const val KEY_EXPLAINED = "explained"
    private const val KEY_SNAP = "snap"
    private const val KEY_GRID = "grid"
    private const val KEY_PRECISION = "precision"
    private const val UNDO_DELAY_MS = 900L

    private var launcherRef: WeakReference<Launcher>? = null
    private var bar: View? = null

    /** DIY mode is on in [activity] (the dot grid shows on its pages). */
    @JvmStatic
    fun isActive(activity: Any?): Boolean {
        val l = launcherRef?.get() ?: return false
        return activity === l && bar?.isAttachedToWindow == true
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** DIY's Snap toggle (on by default). */
    @JvmStatic
    fun snapOn(context: Context): Boolean = prefs(context).getBoolean(KEY_SNAP, true)

    /** DIY's Grid toggle: whether the dot grid is drawn (on by default). */
    @JvmStatic
    fun showGrid(context: Context): Boolean = prefs(context).getBoolean(KEY_GRID, true)

    /** The "DIY mode" item of the home screen's long-press menu. */
    @JvmStatic
    fun onMenuItemClick(v: View): Boolean {
        enter(Launcher.getLauncher(v.context))
        return true
    }

    @JvmStatic
    fun enter(launcher: Launcher) {
        if (isActive(launcher)) return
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
        FoldDiyUndo.onChanged = { updateBar(launcher) }
        showBar(launcher)
        refreshPages(launcher)
        if (wasOff) {
            // After the grid has been rebuilt, so the rebind doesn't close it.
            launcher.dragLayer.postDelayed({
                if (!isActive(launcher)) return@postDelayed
                Snackbar.show(
                    launcher,
                    launcher.getString(R.string.fold_diy_mode_grid_on_free),
                    R.string.undo,
                    null,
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
        bar?.let { (it.parent as? ViewGroup)?.removeView(it) }
        bar = null
        launcherRef = null
        FoldDiyUndo.onChanged = null
        FoldDiyUndo.clear()
        refreshPages(launcher)
    }

    /** DIY mode tap on an app or folder: select it (corner handles). Returns true if handled. */
    @JvmStatic
    fun onItemClick(launcher: Launcher, v: View): Boolean {
        if (!isActive(launcher)) return false
        if (!FoldIconResizeFrame.canResize(v.tag as? com.android.launcher3.model.data.ItemInfo)) return false
        FoldIconResizeFrame.show(launcher, v)
        return true
    }

    private fun setPrecision(launcher: Launcher, n: Int) {
        val prefs = PreferenceManager.getInstance(launcher)
        prefs(launcher).edit().putInt(KEY_PRECISION, n).apply()
        prefs.foldFineGridLast.set(n)
        if (prefs.foldFineGrid.get() != n) {
            FoldIconResizeFrame.dismiss()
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

    // ---- The bar ----

    private const val TAG_SNAP = "snap"
    private const val TAG_GRID = "grid"
    private const val TAG_UNDO = "undo"

    private fun chip(ctx: Context, text: String, dp: (Float) -> Int, onClick: () -> Unit) = TextView(ctx).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        minWidth = dp(40f)
        maxLines = 1
        setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        setOnClickListener { onClick() }
    }

    private fun wrapLp(dp: (Float) -> Int) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(4f)
        }

    private fun showBar(launcher: Launcher) {
        bar?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val ctx: Context = launcher
        val textColor = Color.WHITE
        val accent = Themes.getColorAccent(ctx)
        val dp = { v: Float -> Utilities.dpToPx(v) }

        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(10f), dp(10f), dp(10f))
            background = GradientDrawable().apply {
                cornerRadius = dp(24f).toFloat()
                setColor(0xE6202124.toInt())
            }
            elevation = dp(6f).toFloat()
            isClickable = true // touches on the bar don't reach the workspace
        }

        // Row 1: title, Undo, Done
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            TextView(ctx).apply {
                text = ctx.getString(R.string.fold_diy_mode)
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        row.addView(
            chip(ctx, ctx.getString(R.string.undo), dp) {
                if (!FoldDiyUndo.undo(launcher)) {
                    Snackbar.show(launcher, launcher.getString(R.string.fold_diy_nothing_to_undo), null)
                }
                FoldIconResizeFrame.dismiss()
            }.apply { tag = TAG_UNDO },
            wrapLp(dp),
        )
        row.addView(
            TextView(ctx).apply {
                text = ctx.getString(R.string.fold_diy_mode_done)
                setTextColor(Color.BLACK)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(18f).toFloat()
                    setColor(ColorUtils.blendARGB(accent, Color.WHITE, 0.55f))
                }
                setOnClickListener { exit(launcher) }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4f)
            },
        )
        column.addView(row)

        // Row 2: precision, then Snap and Grid toggles
        val row2 = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, 0)
        }
        FineGrid.PRECISIONS.forEach { n ->
            val label = if (n == FineGrid.FREE) {
                ctx.getString(R.string.fold_fine_grid_precision_free)
            } else {
                ctx.getString(R.string.fold_fine_grid_precision_entry, n)
            }
            row2.addView(
                chip(ctx, label, dp) { setPrecision(launcher, n) }.apply {
                    tag = n
                    contentDescription = if (n == FineGrid.FREE) {
                        ctx.getString(R.string.fold_fine_grid_precision_free_description)
                    } else {
                        ctx.getString(R.string.fold_fine_grid_precision_entry_description, n, n)
                    }
                },
                wrapLp(dp),
            )
        }
        row2.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        row2.addView(
            chip(ctx, ctx.getString(R.string.fold_diy_snap), dp) {
                prefs(launcher).edit().putBoolean(KEY_SNAP, !snapOn(launcher)).apply()
                updateBar(launcher)
            }.apply { tag = TAG_SNAP },
            wrapLp(dp),
        )
        row2.addView(
            chip(ctx, ctx.getString(R.string.fold_diy_grid), dp) {
                prefs(launcher).edit().putBoolean(KEY_GRID, !showGrid(launcher)).apply()
                updateBar(launcher)
                refreshPages(launcher)
            }.apply { tag = TAG_GRID },
            wrapLp(dp),
        )
        column.addView(row2)

        val sp = prefs(launcher)
        if (!sp.getBoolean(KEY_EXPLAINED, false)) {
            sp.edit().putBoolean(KEY_EXPLAINED, true).apply()
            column.addView(
                TextView(ctx).apply {
                    text = ctx.getString(R.string.fold_diy_mode_explainer)
                    setTextColor(ColorUtils.setAlphaComponent(textColor, 0xCC))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(0, dp(6f), dp(6f), dp(2f))
                },
            )
        }

        val dragLayer = launcher.dragLayer
        // The drag layer adds the system bar insets to these margins when the bar is added.
        val lp = BaseDragLayer.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = dp(8f)
            leftMargin = dp(12f)
            rightMargin = dp(12f)
        }
        // Keep it a sensible width on the unfolded screen.
        val maxWidth = dp(560f)
        val wrapper = object : FrameLayout(ctx) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val w = MeasureSpec.getSize(widthMeasureSpec)
                val spec = if (w > maxWidth) MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.EXACTLY) else widthMeasureSpec
                super.onMeasure(spec, heightMeasureSpec)
            }
        }
        wrapper.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dragLayer.addView(wrapper, lp)
        bar = wrapper
        updateBar(launcher)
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

    private fun updateBar(launcher: Launcher) {
        val root = bar ?: return
        val current = PreferenceManager.getInstance(launcher).foldFineGrid.get()
        FineGrid.PRECISIONS.forEach { n ->
            root.findViewWithTag<TextView>(n)?.let { styleChip(launcher, it, n == current) }
        }
        root.findViewWithTag<TextView>(TAG_SNAP)?.let { styleChip(launcher, it, snapOn(launcher)) }
        root.findViewWithTag<TextView>(TAG_GRID)?.let { styleChip(launcher, it, showGrid(launcher)) }
        root.findViewWithTag<TextView>(TAG_UNDO)?.let {
            styleChip(launcher, it, false)
            it.alpha = if (FoldDiyUndo.canUndo) 1f else 0.4f
        }
    }
}
