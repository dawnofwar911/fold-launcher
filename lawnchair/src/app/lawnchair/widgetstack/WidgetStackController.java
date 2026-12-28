package app.lawnchair.widgetstack;

import android.appwidget.AppWidgetHostView;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewParent;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.CellLayout;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherSettings.Favorites;
import com.android.launcher3.PendingAddItemInfo;
import com.android.launcher3.R;
import com.android.launcher3.Workspace;
import com.android.launcher3.celllayout.CellPosMapper.CellPos;
import com.android.launcher3.logging.StatsLogManager;
import com.android.launcher3.model.ModelWriter;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import com.android.launcher3.util.IntArray;
import com.android.launcher3.views.OptionsPopupView;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo;
import com.android.launcher3.widget.PendingAddWidgetInfo;
import com.android.launcher3.widget.PendingAppWidgetHostView;
import com.android.launcher3.widget.WidgetManagerHelper;
import com.android.launcher3.widget.util.WidgetSizes;

import java.util.ArrayList;
import java.util.List;

/**
 * Fold: everything that changes a widget stack: creating one from a drop or the widget picker,
 * adding, removing, reordering and moving widgets out, turning a one-widget stack back into a
 * widget, deleting a stack, and the long-press menus. UI thread only.
 */
public final class WidgetStackController {

    private static final String TAG = "WidgetStackController";

    /** Upper bound on widgets in one stack (One UI allows 10 too). */
    public static final int MAX_WIDGETS = 10;

    private static final long PICK_TIMEOUT_MS = 5 * 60_000L;
    private static final long CONFIGURE_TIMEOUT_MS = 15 * 60_000L;

    // "Create stack" / "Add widget" → widget picker → the next widget added joins this target.
    private static int sPickTargetId = ItemInfo.NO_ID;
    private static long sPickSince;
    private static int sArmedTargetId = ItemInfo.NO_ID;
    private static long sArmedSince;
    private static int sArmedAppWidgetId = -1;

    private WidgetStackController() { }

    // ---------------------------------------------------------------------------------------
    // Eligibility

    /** A widget that can go into a stack: a real, bound app widget (not the Glance, not pending). */
    public static boolean isStackableWidget(@Nullable ItemInfo info) {
        return info instanceof LauncherAppWidgetInfo w
                && w.itemType == Favorites.ITEM_TYPE_APPWIDGET
                && !w.isCustomWidget()
                && w.appWidgetId > 0
                && w.restoreStatus == LauncherAppWidgetInfo.RESTORE_COMPLETED;
    }

    /** A view a widget can be dropped onto to stack with it. */
    public static boolean isStackTarget(@Nullable View view) {
        if (view instanceof WidgetStackView sv) {
            return sv.getStackInfo().size() < MAX_WIDGETS;
        }
        return view instanceof LauncherAppWidgetHostView
                && !(view instanceof PendingAppWidgetHostView)
                && isStackableWidget((ItemInfo) view.getTag());
    }

    /** Same span, or within one cell each way; the stack takes the target's span. */
    public static boolean spansCompatible(@NonNull ItemInfo dragged, @NonNull ItemInfo target) {
        // Fold: DIY fine grid, "about the same size" is within one whole cell
        int tolerance = Math.max(1, app.lawnchair.diy.FineGrid.lastMultiplier);
        return Math.abs(dragged.spanX - target.spanX) <= tolerance
                && Math.abs(dragged.spanY - target.spanY) <= tolerance;
    }

    // ---------------------------------------------------------------------------------------
    // Building stacks

    /**
     * Puts {@code info} into the stack shown by {@code target}, or makes a new stack out of the
     * widget {@code target} and {@code info}. {@code infoView} is the widget's live view, if it
     * has one, so it doesn't have to be inflated again. {@code isNew}: the widget has no row yet.
     *
     * @return the stack view, or null if nothing changed.
     */
    @Nullable
    public static WidgetStackView join(@NonNull Launcher launcher, @NonNull View target,
            @NonNull LauncherAppWidgetInfo info, @Nullable View infoView, boolean isNew) {
        ModelWriter writer = launcher.getModelWriter();
        WidgetStackView stackView;
        WidgetStackInfo stack;
        if (target instanceof WidgetStackView sv) {
            stackView = sv;
            stack = sv.getStackInfo();
        } else if (target.getTag() instanceof LauncherAppWidgetInfo targetInfo) {
            CellLayout layout = parentCellLayout(target);
            if (layout == null) return null;
            CellPos pos = launcher.getCellPosMapper().mapModelToPresenter(targetInfo);

            stack = new WidgetStackInfo();
            stack.spanX = targetInfo.spanX;
            stack.spanY = targetInfo.spanY;
            stack.minSpanX = targetInfo.spanX;
            stack.minSpanY = targetInfo.spanY;
            stack.user = targetInfo.user;
            writer.addItemToDatabase(stack, targetInfo.container, pos.screenId, pos.cellX,
                    pos.cellY);

            targetInfo.rank = 0;
            writer.modifyItemInDatabase(targetInfo, stack.id, 0, 0, 0, stack.spanX, stack.spanY);
            stack.add(targetInfo);

            layout.removeView(target);
            stackView = WidgetStackView.inflate(launcher, stack);
            launcher.getWorkspace().addInScreen(stackView, stack);
            stackView.adoptChildView(targetInfo, target);
        } else {
            return null;
        }

        int oldSpanX = info.spanX;
        int oldSpanY = info.spanY;
        info.rank = stack.size();
        info.spanX = stack.spanX;
        info.spanY = stack.spanY;
        if (isNew) {
            writer.addItemToDatabase(info, stack.id, 0, 0, 0);
        } else {
            writer.modifyItemInDatabase(info, stack.id, 0, 0, 0, stack.spanX, stack.spanY);
        }
        stack.add(info);
        if (oldSpanX != info.spanX || oldSpanY != info.spanY || isNew) {
            updateSizeOptions(launcher, info, infoView);
        }
        stackView.adoptChildView(info, infoView);
        // The widget just added goes on top, like One UI.
        stackView.showPage(stack.size() - 1, true);
        return stackView;
    }

    /** Dropped a dragged widget onto a widget or stack. {@code draggedView} may be null. */
    public static boolean onWidgetDroppedOnStackTarget(@NonNull Launcher launcher,
            @NonNull View target, @NonNull LauncherAppWidgetInfo dragged,
            @Nullable View draggedView) {
        try {
            return join(launcher, target, dragged, draggedView, false) != null;
        } catch (RuntimeException e) {
            Log.e(TAG, "Couldn't stack widgets", e);
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Changing stacks

    /** After widgets left a stack: renumber, or turn it back into a widget, or delete it. */
    public static void onChildrenChanged(@NonNull Launcher launcher, @NonNull WidgetStackView sv) {
        WidgetStackInfo stack = sv.getStackInfo();
        int n = stack.size();
        if (n == 0) {
            CellLayout layout = parentCellLayout(sv);
            if (layout != null) layout.removeView(sv);
            launcher.getModelWriter().deleteItemFromDatabase(stack, "widget stack is empty");
            return;
        }
        if (n == 1) {
            dissolve(launcher, sv);
            return;
        }
        persistOrder(launcher, stack);
        sv.ensureChildren();
        sv.requestLayout();
    }

    /** Turns a one-widget stack back into a normal widget in the same place. */
    public static void dissolve(@NonNull Launcher launcher, @NonNull WidgetStackView sv) {
        WidgetStackInfo stack = sv.getStackInfo();
        if (stack.size() != 1) return;
        LauncherAppWidgetInfo child = stack.getContents().get(0);
        View childView = sv.releaseChildView(child);
        CellPos pos = launcher.getCellPosMapper().mapModelToPresenter(stack);
        CellLayout layout = parentCellLayout(sv);
        if (layout != null) layout.removeView(sv);
        stack.remove(child);

        ModelWriter writer = launcher.getModelWriter();
        child.rank = 0;
        writer.modifyItemInDatabase(child, stack.container, pos.screenId, pos.cellX, pos.cellY,
                stack.spanX, stack.spanY);
        writer.deleteItemFromDatabase(stack, "widget stack down to one widget");
        placeOnWorkspace(launcher, child, childView);
    }

    /** Deletes a widget from its stack (and unbinds it). */
    public static void removeWidget(@NonNull Launcher launcher, @NonNull WidgetStackView sv,
            @NonNull LauncherAppWidgetInfo child) {
        WidgetStackInfo stack = sv.getStackInfo();
        int index = stack.getContents().indexOf(child);
        if (index < 0) return;
        stack.remove(child);
        sv.releaseChildView(child);
        if (stack.activeIndex >= index && stack.activeIndex > 0) stack.activeIndex--;
        launcher.getModelWriter().deleteWidgetInfo(child, launcher.getAppWidgetHolder(),
                "removed from widget stack");
        WidgetStackUsage.forget(launcher, child.appWidgetId);
        onChildrenChanged(launcher, sv);
    }

    /** Moves a widget out of its stack to free space on the home screen. */
    public static boolean moveWidgetToWorkspace(@NonNull Launcher launcher,
            @NonNull WidgetStackView sv, @NonNull LauncherAppWidgetInfo child) {
        WidgetStackInfo stack = sv.getStackInfo();
        if (!stack.getContents().contains(child)) return false;
        Workspace<?> workspace = launcher.getWorkspace();
        int[] cell = new int[2];
        int screenId = findSpace(workspace, child.spanX, child.spanY, cell);
        if (screenId < 0) {
            Toast.makeText(launcher, R.string.out_of_space, Toast.LENGTH_SHORT).show();
            return false;
        }
        int index = stack.getContents().indexOf(child);
        stack.remove(child);
        View childView = sv.releaseChildView(child);
        if (stack.activeIndex >= index && stack.activeIndex > 0) stack.activeIndex--;
        child.rank = 0;
        launcher.getModelWriter().modifyItemInDatabase(child, Favorites.CONTAINER_DESKTOP,
                screenId, cell[0], cell[1], child.spanX, child.spanY);
        placeOnWorkspace(launcher, child, childView);
        int page = workspace.getPageIndexForScreenId(screenId);
        if (page >= 0 && page != workspace.getCurrentPage()) workspace.snapToPage(page);
        onChildrenChanged(launcher, sv);
        return true;
    }

    /** Applies a new order from the edit sheet, keeping the same widget on top. */
    public static void reorder(@NonNull Launcher launcher, @NonNull WidgetStackView sv,
            @NonNull List<LauncherAppWidgetInfo> newOrder) {
        WidgetStackInfo stack = sv.getStackInfo();
        if (newOrder.size() != stack.size() || !stack.getContents().containsAll(newOrder)) return;
        LauncherAppWidgetInfo active = stack.getActive();
        List<LauncherAppWidgetInfo> contents = stack.getContents();
        contents.clear();
        contents.addAll(newOrder);
        if (active != null) stack.activeIndex = Math.max(0, contents.indexOf(active));
        persistOrder(launcher, stack);
        sv.ensureChildren();
        sv.requestLayout();
    }

    private static void persistOrder(Launcher launcher, WidgetStackInfo stack) {
        List<LauncherAppWidgetInfo> contents = stack.getContents();
        for (int i = 0; i < contents.size(); i++) {
            LauncherAppWidgetInfo child = contents.get(i);
            if (child.rank != i) {
                child.rank = i;
                launcher.getModelWriter().modifyItemInDatabase(child, stack.id, 0, 0, 0,
                        stack.spanX, stack.spanY);
            }
        }
    }

    public static void setOption(@NonNull Launcher launcher, @NonNull WidgetStackView sv, int flag,
            boolean on) {
        WidgetStackInfo stack = sv.getStackInfo();
        stack.setOption(flag, on);
        launcher.getModelWriter().updateItemInDatabase(stack);
        sv.scheduleRotation();
    }

    public static void setRotateMinutes(@NonNull Launcher launcher, @NonNull WidgetStackView sv,
            int minutes) {
        WidgetStackInfo stack = sv.getStackInfo();
        stack.setRotateMinutes(minutes);
        launcher.getModelWriter().updateItemInDatabase(stack);
        sv.scheduleRotation();
    }

    /** Gives a widget the stack's size (after the stack was resized). */
    static void resizeChild(@NonNull Launcher launcher, @NonNull WidgetStackInfo stack,
            @NonNull LauncherAppWidgetInfo child, @Nullable View childView) {
        launcher.getModelWriter().modifyItemInDatabase(child, stack.id, 0, 0, 0,
                stack.spanX, stack.spanY);
        updateSizeOptions(launcher, child, childView);
    }

    private static void updateSizeOptions(Context context, LauncherAppWidgetInfo info,
            @Nullable View view) {
        try {
            if (view instanceof AppWidgetHostView hv && hv.getAppWidgetInfo() != null) {
                WidgetSizes.updateWidgetSizeRanges(hv, context, info.spanX, info.spanY);
            } else {
                LauncherAppWidgetProviderInfo p = new WidgetManagerHelper(context)
                        .getLauncherAppWidgetInfo(info.appWidgetId, info.providerName);
                WidgetSizes.updateWidgetSizeRangesAsync(info.appWidgetId, p, context,
                        info.spanX, info.spanY);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Couldn't update widget size options", e);
        }
    }

    /** Deletes a stack and all its widgets (dragged to Remove). */
    public static void deleteStackFromDb(@NonNull Launcher launcher,
            @NonNull WidgetStackInfo stack, @Nullable String reason) {
        ModelWriter writer = launcher.getModelWriter();
        for (LauncherAppWidgetInfo child : new ArrayList<>(stack.getContents())) {
            writer.deleteWidgetInfo(child, launcher.getAppWidgetHolder(), reason);
        }
        writer.deleteItemFromDatabase(stack, reason);
    }

    /**
     * A pending widget inside a stack asks the launcher to rebind it (host started listening,
     * restore finished). Widgets in stacks are never put on the workspace directly.
     *
     * @return true if {@code info} belongs to a stack and was handled here.
     */
    public static boolean rebindStackWidget(@NonNull Launcher launcher,
            @NonNull LauncherAppWidgetInfo info) {
        if (!WidgetStackLoader.isStackChildContainer(info.container)) return false;
        View v = launcher.getWorkspace().getViewByItemId(info.container);
        if (v instanceof WidgetStackView sv) {
            sv.rebindChild(info);
        }
        return true;
    }

    /** Package removed etc.: drop matching widgets from stacks. */
    public static void removeMatching(@NonNull Launcher launcher, @NonNull WidgetStackView sv,
            @NonNull java.util.function.Predicate<ItemInfo> matcher) {
        WidgetStackInfo stack = sv.getStackInfo();
        boolean changed = false;
        for (LauncherAppWidgetInfo child : new ArrayList<>(stack.getContents())) {
            if (matcher.test(child)) {
                stack.remove(child);
                sv.releaseChildView(child);
                changed = true;
            }
        }
        if (changed) {
            stack.activeIndex = 0;
            onChildrenChanged(launcher, sv);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Widget picker: "Create stack" and "Add widget"

    /** Opens the widget picker; the widget added next joins {@code target}. */
    public static void pickWidgetFor(@NonNull Launcher launcher, @NonNull View target) {
        if (!(target.getTag() instanceof ItemInfo info)) return;
        sPickTargetId = info.id;
        sPickSince = SystemClock.uptimeMillis();
        sArmedTargetId = ItemInfo.NO_ID;
        AbstractFloatingView.closeAllOpenViews(launcher);
        if (!launcher.openWidgetPicker()) {
            clearPick();
        } else {
            Toast.makeText(launcher, R.string.fold_widget_stack_pick_hint, Toast.LENGTH_SHORT)
                    .show();
        }
    }

    public static void clearPick() {
        sPickTargetId = ItemInfo.NO_ID;
    }

    /**
     * The picker's Add button: if a stack is waiting for a widget, add it at the stack's place;
     * {@link #onCompleteAddAppWidget} then puts it in the stack.
     */
    public static boolean onPickerAdd(@NonNull Launcher launcher, @NonNull PendingAddItemInfo item) {
        if (sPickTargetId == ItemInfo.NO_ID) return false;
        int targetId = sPickTargetId;
        sPickTargetId = ItemInfo.NO_ID;
        if (SystemClock.uptimeMillis() - sPickSince > PICK_TIMEOUT_MS) return false;
        if (!(item instanceof PendingAddWidgetInfo pw)
                || pw.itemType != Favorites.ITEM_TYPE_APPWIDGET) {
            return false;
        }
        View target = launcher.getWorkspace().getViewByItemId(targetId);
        if (!isStackTarget(target)) return false;
        ItemInfo targetInfo = (ItemInfo) target.getTag();
        CellPos pos = launcher.getCellPosMapper().mapModelToPresenter(targetInfo);
        if (pw.bindOptions == null) {
            pw.bindOptions = pw.getDefaultSizeOptions(launcher);
        }
        sArmedTargetId = targetId;
        sArmedSince = SystemClock.uptimeMillis();
        sArmedAppWidgetId = -1;
        launcher.addPendingItem(pw, targetInfo.container, pos.screenId,
                new int[] {pos.cellX, pos.cellY}, targetInfo.spanX, targetInfo.spanY);
        return true;
    }

    /**
     * Called by Launcher#completeAddAppWidget before the widget goes onto the workspace.
     *
     * @return true if the widget was taken into a stack (or is waiting for its configuration
     *         activity before joining one) and the launcher must not place it.
     */
    public static boolean onCompleteAddAppWidget(@NonNull Launcher launcher,
            @NonNull LauncherAppWidgetInfo launcherInfo, @Nullable View hostView,
            boolean showPendingWidget) {
        if (sArmedTargetId == ItemInfo.NO_ID) return false;
        if (SystemClock.uptimeMillis() - sArmedSince > CONFIGURE_TIMEOUT_MS
                || (sArmedAppWidgetId != -1 && sArmedAppWidgetId != launcherInfo.appWidgetId)) {
            sArmedTargetId = ItemInfo.NO_ID;
            sArmedAppWidgetId = -1;
            return false;
        }
        View target = launcher.getWorkspace().getViewByItemId(sArmedTargetId);
        if (!isStackTarget(target)) {
            // The stack went away while the picker or the configuration activity was open.
            sArmedTargetId = ItemInfo.NO_ID;
            sArmedAppWidgetId = -1;
            launcher.getAppWidgetHolder().deleteAppWidgetId(launcherInfo.appWidgetId);
            Toast.makeText(launcher, R.string.fold_widget_stack_gone, Toast.LENGTH_SHORT).show();
            return true;
        }
        if (showPendingWidget) {
            // The widget's configuration activity is open; it joins once configured.
            sArmedAppWidgetId = launcherInfo.appWidgetId;
            return true;
        }
        sArmedTargetId = ItemInfo.NO_ID;
        sArmedAppWidgetId = -1;
        try {
            if (hostView != null) hostView.setVisibility(View.VISIBLE);
            if (hostView instanceof AppWidgetHostView hv) {
                launcher.getItemInflater().prepareAppWidget(hv, launcherInfo);
            }
            if (join(launcher, target, launcherInfo, hostView, true) == null) {
                launcher.getAppWidgetHolder().deleteAppWidgetId(launcherInfo.appWidgetId);
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "Couldn't add the widget to the stack", e);
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------
    // Long-press menus

    /** Shows the menu for a widget or stack the user long-pressed and let go of. */
    public static void showMenu(@NonNull Launcher launcher, @NonNull View view) {
        List<OptionsPopupView.OptionItem> items = new ArrayList<>();
        if (view instanceof WidgetStackView sv) {
            WidgetStackInfo stack = sv.getStackInfo();
            items.add(item(launcher, R.string.fold_widget_stack_edit, R.drawable.ic_edit, v -> {
                WidgetStackEditSheet.show(launcher, sv);
                return true;
            }));
            if (stack.size() < MAX_WIDGETS) {
                items.add(item(launcher, R.string.fold_widget_stack_add,
                        R.drawable.ic_fold_stack_add, v -> {
                            pickWidgetFor(launcher, sv);
                            return true;
                        }));
            }
            items.add(item(launcher, R.string.fold_widget_stack_remove_current,
                    R.drawable.ic_fold_stack_remove, v -> {
                        LauncherAppWidgetInfo active = stack.getActive();
                        if (active != null) removeWidget(launcher, sv, active);
                        return true;
                    }));
            boolean rotate = stack.hasOption(WidgetStackInfo.FLAG_AUTO_ROTATE);
            items.add(item(launcher, launcher.getString(rotate
                            ? R.string.fold_widget_stack_auto_rotate_on
                            : R.string.fold_widget_stack_auto_rotate_off),
                    R.drawable.ic_fold_stack_rotate, v -> {
                        setOption(launcher, sv, WidgetStackInfo.FLAG_AUTO_ROTATE, !rotate);
                        return true;
                    }));
            boolean smart = stack.hasOption(WidgetStackInfo.FLAG_SMART_ORDER);
            items.add(item(launcher, launcher.getString(smart
                            ? R.string.fold_widget_stack_smart_on
                            : R.string.fold_widget_stack_smart_off),
                    R.drawable.ic_fold_stack_smart, v -> {
                        setOption(launcher, sv, WidgetStackInfo.FLAG_SMART_ORDER, !smart);
                        return true;
                    }));
        } else if (isStackTarget(view)) {
            items.add(item(launcher, R.string.fold_widget_stack_create, R.drawable.ic_fold_stack,
                    v -> {
                        pickWidgetFor(launcher, view);
                        return true;
                    }));
        }
        // Fold: DIY grid, draw a widget's contents smaller or bigger in its cells
        if (view instanceof LauncherAppWidgetHostView && !(view instanceof WidgetStackView)
                && view.getTag() instanceof ItemInfo wi
                && wi.container == Favorites.CONTAINER_DESKTOP) {
            items.add(item(launcher, R.string.fold_widget_scale, R.drawable.ic_aspect_ratio,
                    v -> {
                        app.lawnchair.diy.ItemResizeSheet.showWidgetSheet(launcher, view);
                        return true;
                    }));
        }
        if (items.isEmpty()) return;
        Rect bounds = new Rect();
        launcher.getDragLayer().getDescendantRectRelativeToSelf(view, bounds);
        // Fold: anchor the popup to the widget's leading edge like an app icon's popup (above the
        // widget when there's room, else below), instead of hanging it off the widget's middle.
        int anchor = Math.min(bounds.width(), launcher.getDeviceProfile().iconSizePx);
        boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        if (rtl) {
            bounds.left = bounds.right - anchor;
        } else {
            bounds.right = bounds.left + anchor;
        }
        OptionsPopupView.show(launcher, new RectF(bounds), items, true);
    }

    private static OptionsPopupView.OptionItem item(Launcher launcher, int labelRes, int iconRes,
            View.OnLongClickListener click) {
        return item(launcher, launcher.getString(labelRes), iconRes, click);
    }

    private static OptionsPopupView.OptionItem item(Launcher launcher, CharSequence label,
            int iconRes, View.OnLongClickListener click) {
        Drawable icon = ContextCompat.getDrawable(launcher, iconRes);
        return new OptionsPopupView.OptionItem(label, icon,
                StatsLogManager.LauncherEvent.IGNORE, click);
    }

    // ---------------------------------------------------------------------------------------
    // Helpers

    /** Adds a widget's view (or a freshly inflated one) back to the workspace at its position. */
    static void placeOnWorkspace(Launcher launcher, LauncherAppWidgetInfo info,
            @Nullable View view) {
        View v = view;
        if (v == null) {
            v = launcher.getItemInflater().inflateItem(info);
        } else if (v instanceof AppWidgetHostView hv) {
            launcher.getItemInflater().prepareAppWidget(hv, info);
        }
        if (v == null) return;
        v.setOnLongClickListener(null);
        v.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        launcher.getWorkspace().addInScreen(v, info);
        updateSizeOptions(launcher, info, v);
    }

    @Nullable
    static CellLayout parentCellLayout(View v) {
        ViewParent p = v.getParent();
        if (p == null) return null;
        ViewParent pp = p.getParent();
        return pp instanceof CellLayout cl ? cl : null;
    }

    private static int findSpace(Workspace<?> workspace, int spanX, int spanY, int[] outCell) {
        IntArray order = workspace.getScreenOrder();
        int current = workspace.getCurrentPage();
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < order.size(); i++) {
                if (pass == 0 && i != current) continue;
                if (pass == 1 && i == current) continue;
                View page = workspace.getPageAt(i);
                if (page instanceof CellLayout cl && cl.findCellForSpan(outCell, spanX, spanY)) {
                    return order.get(i);
                }
            }
        }
        return -1;
    }
}
