package app.lawnchair.diy

import android.view.View
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.R
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.popup.SystemShortcut
import kotlin.math.roundToInt

/**
 * Origami: the DIY grid's "Resize" sheets.
 *
 * - App icon / folder (long press > Resize): icon size 60-160 %, label on/off and, with the fine
 *   grid on, how many sub-cells it takes (its footprint, kept centred).
 * - Widget (long press menu > Scale contents): 70-130 %.
 *
 * Every change is applied to the view right away and saved per item ([FoldItemStyles]).
 */
object ItemResizeSheet {

    /** Long-press shortcut for app icons on the desktop. */
    @JvmField
    val RESIZE = SystemShortcut.Factory { launcher: LawnchairLauncher, itemInfo: ItemInfo, view: View ->
        if (!canResize(launcher, itemInfo)) null else Resize(launcher, itemInfo, view)
    }

    @JvmStatic
    fun canResize(launcher: Launcher, info: ItemInfo?): Boolean {
        if (info == null || info.container != Favorites.CONTAINER_DESKTOP) return false
        if (!FineGrid.isIconLike(info)) return false
        val prefs2 = PreferenceManager2.getInstance(launcher)
        return !prefs2.lockHomeScreen.firstCached()
    }

    class Resize(
        launcher: LawnchairLauncher,
        itemInfo: ItemInfo,
        originalView: View,
    ) : SystemShortcut<LawnchairLauncher>(R.drawable.ic_aspect_ratio, R.string.fold_resize, launcher, itemInfo, originalView) {
        override fun onClick(v: View) {
            AbstractFloatingView.closeAllOpenViews(mTarget)
            showIconSheet(mTarget, mOriginalView)
        }
    }

    /** The resize sheet for an app icon or folder on the desktop. */
    @JvmStatic
    fun showIconSheet(launcher: Launcher, view: View) {
        val info = view.tag as? ItemInfo ?: return
        val m = FineGrid.multiplier(launcher.deviceProfile.inv)
        ComposeBottomSheet.show(context = launcher) {
            val start = remember { FoldItemStyles.get(info.id) ?: FoldItemStyles.Style() }
            var scale by remember { mutableFloatStateOf(start.iconScale) }
            var hideLabel by remember { mutableStateOf(start.hideLabel) }
            var footprint by remember { mutableIntStateOf(info.spanX.coerceAtLeast(1)) }

            fun save() {
                FoldItemStyles.set(launcher, info.id, start.copy(iconScale = scale, hideLabel = hideLabel))
                FoldItemStyles.apply(view, true)
                if (view is com.android.launcher3.BubbleTextView) view.setTextVisibility(!hideLabel)
                view.requestLayout()
                (view.parent as? View)?.requestLayout()
            }

            ModalBottomSheetContent(
                title = { Text(stringResource(R.string.fold_resize)) },
                buttons = {
                    TextButton(onClick = {
                        scale = 1f
                        hideLabel = false
                        save()
                        if (m > 1 && footprint != m && setFootprint(launcher, view, info, m)) footprint = m
                    }) { Text(stringResource(R.string.fold_resize_reset)) }
                    TextButton(onClick = { close(true) }) { Text(stringResource(android.R.string.ok)) }
                },
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    LabeledSlider(
                        label = stringResource(R.string.fold_resize_icon_size, (scale * 100).roundToInt()),
                        value = scale,
                        range = FoldItemStyles.MIN_ICON_SCALE..FoldItemStyles.MAX_ICON_SCALE,
                        steps = 41, // 5 % steps
                        onChange = { scale = (it * 20).roundToInt() / 20f },
                        onDone = { save() },
                    )
                    SwitchPreference(
                        checked = !hideLabel,
                        onCheckedChange = {
                            hideLabel = !it
                            save()
                        },
                        label = stringResource(R.string.fold_resize_show_label),
                    )
                    if (m > 1) {
                        val max = (m * 2).coerceAtMost(
                            // Origami: this page's own grid (the wide inner page's with separate layouts on)
                            minOf(launcher.deviceProfile.homeColumns, launcher.deviceProfile.homeRows),
                        )
                        var pending by remember { mutableFloatStateOf(footprint.toFloat()) }
                        LabeledSlider(
                            label = stringResource(R.string.fold_resize_footprint, pending.roundToInt(), pending.roundToInt()),
                            value = pending,
                            range = 1f..max.toFloat(),
                            steps = (max - 2).coerceAtLeast(0),
                            onChange = { pending = it.roundToInt().toFloat() },
                            onDone = {
                                val n = pending.roundToInt()
                                if (n != footprint) {
                                    if (setFootprint(launcher, view, info, n)) {
                                        footprint = n
                                    } else {
                                        pending = footprint.toFloat()
                                        Toast.makeText(launcher, R.string.fold_resize_no_room, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    /** The "Scale contents" sheet for a widget on the desktop. */
    @JvmStatic
    fun showWidgetSheet(launcher: Launcher, view: View) {
        val info = view.tag as? ItemInfo ?: return
        ComposeBottomSheet.show(context = launcher) {
            val start = remember { FoldItemStyles.get(info.id) ?: FoldItemStyles.Style() }
            var scale by remember { mutableFloatStateOf(start.widgetScale) }

            fun save(reset: Boolean = false) {
                // Fold: Reset also drops DIY's scale-to-fit box (laid out at its cells again)
                val aspect = if (reset) 0f else start.widgetAspect
                FoldItemStyles.set(launcher, info.id, start.copy(widgetScale = scale, widgetAspect = aspect))
                view.requestLayout()
                (view.parent as? View)?.requestLayout()
            }

            ModalBottomSheetContent(
                title = { Text(stringResource(R.string.fold_widget_scale)) },
                text = { Text(stringResource(R.string.fold_widget_scale_description)) },
                buttons = {
                    TextButton(onClick = {
                        scale = 1f
                        save(reset = true)
                    }) { Text(stringResource(R.string.fold_resize_reset)) }
                    TextButton(onClick = { close(true) }) { Text(stringResource(android.R.string.ok)) }
                },
            ) {
                // Fold: 70-130 %, widened to a scale DIY resizing set beyond it
                val lo = minOf(FoldItemStyles.SHEET_MIN_WIDGET_SCALE, (start.widgetScale * 20).roundToInt() / 20f)
                val hi = maxOf(FoldItemStyles.SHEET_MAX_WIDGET_SCALE, (start.widgetScale * 20).roundToInt() / 20f)
                LabeledSlider(
                    label = stringResource(R.string.fold_widget_scale_value, (scale * 100).roundToInt()),
                    value = scale,
                    range = lo..hi,
                    steps = (((hi - lo) / 0.05f).roundToInt() - 1).coerceAtLeast(0), // 5 % steps
                    onChange = { scale = (it * 20).roundToInt() / 20f },
                    onDone = { save() },
                )
            }
        }
    }

    /**
     * Gives an icon a square footprint of [size] sub-cells, kept centred on where it is. Returns
     * false (and changes nothing) when the space is taken.
     */
    @JvmStatic
    fun setFootprint(launcher: Launcher, view: View, info: ItemInfo, size: Int): Boolean {
        val cl = view.parent?.parent as? CellLayout ?: return false
        val lp = view.layoutParams as? CellLayoutLayoutParams ?: return false
        if (size < 1 || size > cl.countX || size > cl.countY) return false
        val top = cl.foldReservedRows
        val x = ((lp.cellX * 2 + lp.cellHSpan - size) / 2).coerceIn(0, cl.countX - size)
        val y = ((lp.cellY * 2 + lp.cellVSpan - size) / 2).coerceIn(minOf(top, cl.countY - size), cl.countY - size)
        cl.markCellsAsUnoccupiedForView(view)
        val ok = cl.isRegionVacant(x, y, size, size)
        if (ok) {
            lp.cellX = x
            lp.cellY = y
            lp.tmpCellX = x
            lp.tmpCellY = y
            lp.cellHSpan = size
            lp.cellVSpan = size
            info.spanX = size
            info.spanY = size
            launcher.modelWriter.modifyItemInDatabase(info, info.container, info.screenId, x, y, size, size)
        }
        cl.markCellsAsOccupiedForView(view)
        view.requestLayout()
        if (view is FolderIcon) view.invalidate()
        return ok
    }

    @Composable
    private fun LabeledSlider(
        label: String,
        value: Float,
        range: ClosedFloatingPointRange<Float>,
        steps: Int,
        onChange: (Float) -> Unit,
        onDone: () -> Unit,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(label)
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onChange,
                valueRange = range,
                steps = steps,
                onValueChangeFinished = onDone,
            )
        }
    }
}
