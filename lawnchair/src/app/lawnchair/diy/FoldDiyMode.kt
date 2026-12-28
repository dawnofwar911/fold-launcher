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
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.util.Themes
import com.android.launcher3.views.BaseDragLayer
import com.android.launcher3.views.Snackbar
import java.lang.ref.WeakReference

/**
 * Fold Launcher: DIY mode, entered from the home screen's long-press menu.
 *
 * Turns the fine grid on if it is off (at the precision used last, 4x by default, with Undo),
 * shows the dot grid on every page and a small bar at the top with the precision (2x / 3x / 4x)
 * and Done. While it is on, dragging and resizing snap to the sub-cells (as they always do with
 * the fine grid). Done leaves the mode; the fine grid stays on. The first time, the bar also
 * explains what the mode does.
 */
object FoldDiyMode {

    private const val PREFS = "fold_diy_mode"
    private const val KEY_EXPLAINED = "explained"
    private const val UNDO_DELAY_MS = 900L

    private var launcherRef: WeakReference<Launcher>? = null
    private var bar: View? = null

    /** DIY mode is on in [activity] (the dot grid shows on its pages). */
    @JvmStatic
    fun isActive(activity: Any?): Boolean {
        val l = launcherRef?.get() ?: return false
        return activity === l && bar?.isAttachedToWindow == true
    }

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
        val wasOff = prefs.foldFineGrid.get() < FineGrid.MIN
        if (wasOff) {
            val last = prefs.foldFineGridLast.get().let { if (it in FineGrid.MIN..FineGrid.MAX) it else FineGrid.DEFAULT }
            prefs.foldFineGridLast.set(last)
            prefs.foldFineGrid.set(last) // rebuilds the grid; the loader converts the layout
        }
        launcherRef = WeakReference(launcher)
        showBar(launcher)
        refreshPages(launcher)
        if (wasOff) {
            // After the grid has been rebuilt, so the rebind doesn't close it.
            launcher.dragLayer.postDelayed({
                if (!isActive(launcher)) return@postDelayed
                Snackbar.show(
                    launcher,
                    launcher.getString(R.string.fold_diy_mode_grid_on, prefs.foldFineGrid.get()),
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
        bar?.let { (it.parent as? ViewGroup)?.removeView(it) }
        bar = null
        launcherRef = null
        refreshPages(launcher)
    }

    private fun setPrecision(launcher: Launcher, n: Int) {
        val prefs = PreferenceManager.getInstance(launcher)
        prefs.foldFineGridLast.set(n)
        if (prefs.foldFineGrid.get() != n) prefs.foldFineGrid.set(n)
        updateChips(launcher)
        launcher.dragLayer.postDelayed({ refreshPages(launcher) }, UNDO_DELAY_MS)
    }

    private fun refreshPages(launcher: Launcher) {
        val workspace = launcher.workspace ?: return
        for (i in 0 until workspace.childCount) {
            (workspace.getChildAt(i) as? CellLayout)?.invalidate()
        }
    }

    // ---- The bar ----

    private val chipIds = intArrayOf(FineGrid.MIN, 3, FineGrid.MAX)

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
        chipIds.forEach { n ->
            row.addView(
                TextView(ctx).apply {
                    tag = n
                    text = ctx.getString(R.string.fold_fine_grid_precision_entry, n)
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    minWidth = dp(44f)
                    setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                    contentDescription = ctx.getString(R.string.fold_fine_grid_precision_entry_description, n, n)
                    setOnClickListener { setPrecision(launcher, n) }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(4f)
                },
            )
        }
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
        val sp = launcher.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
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
        updateChips(launcher)
    }

    private fun updateChips(launcher: Launcher) {
        val root = bar ?: return
        val current = PreferenceManager.getInstance(launcher).foldFineGrid.get()
        val accent = Themes.getColorAccent(launcher)
        chipIds.forEach { n ->
            val chip = root.findViewWithTag<TextView>(n) ?: return@forEach
            val selected = n == current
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
}
