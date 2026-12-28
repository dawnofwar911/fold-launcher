package app.lawnchair.widgetstack;

import android.view.HapticFeedbackConstants;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.CellLayout;
import com.android.launcher3.DropTarget.DragObject;
import com.android.launcher3.Launcher;
import com.android.launcher3.ShortcutAndWidgetContainer;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import com.android.launcher3.widget.LauncherAppWidgetHostView;

/**
 * Fold: the workspace's side of widget stacks during drag and drop.
 *
 * <ul>
 *   <li>While a widget from the home screen is held with its centre over another widget (or a
 *   stack) of a compatible size, that widget is highlighted and dropping makes or grows a
 *   stack instead of reordering.</li>
 *   <li>A long press on a widget or stack that is let go without moving shows the stack menu
 *   ("Create stack", or "Edit stack" and friends), next to the usual resize frame.</li>
 * </ul>
 */
public final class WidgetStackDropHelper {

    /** The dragged widget's centre must be this far inside the target (fraction per side). */
    private static final float TARGET_INSET = 0.18f;

    private final Launcher mLauncher;
    private final int[] mTmpCell = new int[2];

    @Nullable private View mHoverTarget;
    @Nullable private View mDropTarget;

    public WidgetStackDropHelper(@NonNull Launcher launcher) {
        mLauncher = launcher;
    }

    // ---------------------------------------------------------------------------------------
    // Drag over / drop

    /**
     * @param layout the page under the drag (null over the dock), {@code center} in its
     *               coordinates
     * @param dragChild the view being dragged from the workspace, or null for external drags
     * @return true while the drop would stack (the workspace then skips reordering)
     */
    public boolean onDragOver(@Nullable CellLayout layout, float[] center,
            @Nullable ItemInfo dragged, @Nullable View dragChild) {
        View target = null;
        if (layout != null && dragChild != null && dragged != null
                && WidgetStackController.isStackableWidget(dragged)) {
            layout.pointToCellExact((int) center[0], (int) center[1], mTmpCell);
            View v = layout.getChildAt(mTmpCell[0], mTmpCell[1]);
            if (v != null && v != dragChild
                    && WidgetStackController.isStackTarget(v)
                    && WidgetStackController.spansCompatible(dragged, (ItemInfo) v.getTag())
                    && isNearCentre(layout.getShortcutsAndWidgets(), v, center)) {
                target = v;
            }
        }
        setHover(target);
        return target != null;
    }

    private static boolean isNearCentre(ShortcutAndWidgetContainer container, View v,
            float[] center) {
        float x = center[0] - container.getLeft();
        float y = center[1] - container.getTop();
        float insetX = v.getWidth() * TARGET_INSET;
        float insetY = v.getHeight() * TARGET_INSET;
        return x >= v.getLeft() + insetX && x <= v.getRight() - insetX
                && y >= v.getTop() + insetY && y <= v.getBottom() - insetY;
    }

    private void setHover(@Nullable View target) {
        if (target == mHoverTarget) return;
        if (mHoverTarget != null) WidgetStackView.setDropHover(mHoverTarget, false);
        mHoverTarget = target;
        if (target != null) {
            WidgetStackView.setDropHover(target, true);
            target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK,
                    HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
        }
    }

    /** Workspace#onDragExit: remembers the target if the drop is going to stack. */
    public void onDragExit(boolean stacking) {
        mDropTarget = stacking ? mHoverTarget : null;
        setHover(null);
    }

    /** Clears hover feedback (the drag left the target). */
    public void clearHover() {
        setHover(null);
    }

    /**
     * Workspace#onDrop for a drag that started on the workspace.
     *
     * @param cell the dragged view (a widget's live view rides inside the drag view)
     * @return true if the drop was turned into a stack and the workspace must not move the item
     */
    public boolean onDrop(@NonNull DragObject d, @Nullable View cell) {
        View target = mDropTarget;
        mDropTarget = null;
        if (target == null || target.getParent() == null || d.cancelled) return false;
        if (!(d.dragInfo instanceof LauncherAppWidgetInfo info)) return false;
        if (!WidgetStackController.isStackableWidget(info)) return false;

        View widgetView = cell;
        if (cell instanceof LauncherAppWidgetHostView && d.dragView != null) {
            // Take the live widget out of the drag view without putting it back on the page.
            d.dragView.detachContentView(/* reattachToPreviousParent= */ false);
        }
        if (widgetView != null && widgetView.getParent() instanceof ShortcutAndWidgetContainer
                && widgetView.getParent().getParent() instanceof CellLayout cl) {
            cl.removeView(widgetView);
        }
        d.deferDragViewCleanupPostAnimation = false;

        boolean ok = WidgetStackController.onWidgetDroppedOnStackTarget(
                mLauncher, target, info, widgetView);
        if (!ok && widgetView != null && widgetView.getParent() == null) {
            // Put the widget back where it was.
            widgetView.setVisibility(View.VISIBLE);
            mLauncher.getWorkspace().addInScreen(widgetView, info);
        }
        WidgetStackView.setDropHover(target, false);
        return true;
    }

    // ---------------------------------------------------------------------------------------
    // Drag lifecycle

    /** Workspace#onDragStart (a real drag: the finger moved past the long-press popup). */
    public void onDragStart(@NonNull DragObject d) {
        WidgetStackController.clearPick();
    }

    /** Workspace#onDragEnd. The long-press popup is FoldWidgetLongPress's, not shown here. */
    public void onDragEnd() {
        mHoverTarget = null;
    }
}
