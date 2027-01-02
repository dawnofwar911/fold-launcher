package app.lawnchair.widgetstack;

import android.appwidget.AppWidgetProviderInfo;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.AppWidgetResizeFrame;
import com.android.launcher3.CellLayout;
import com.android.launcher3.DropTarget;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherConstants.ActivityCodes;
import com.android.launcher3.LauncherSettings.Favorites;
import com.android.launcher3.R;
import com.android.launcher3.dragndrop.DragOptions;
import com.android.launcher3.logging.StatsLogManager;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.util.PendingRequestArgs;
import com.android.launcher3.views.OptionsPopupView;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo;
import com.android.launcher3.widget.PendingAppWidgetHostView;

import java.util.ArrayList;
import java.util.List;

import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;
import app.lawnchair.preferences2.PreferenceManager2;

/**
 * Fold: long press on a home screen widget or widget stack, the One UI / Pixel way.
 *
 * <p>The long press is a pre-drag, like an app icon's: one popup appears anchored to the widget
 * straight away and the workspace stays put. Only when the finger moves past the drag threshold
 * does the popup close, the drag start and the workspace go spring-loaded. Let go without moving
 * and the popup stays for a tap:
 * <ul>
 *   <li>Widget: Resize, Widget settings (configurable widgets), Make separate (a widget both
 *       screens share, with separate home screens), Create stack, Remove (and Scale contents
 *       while the DIY fine grid is on).</li>
 *   <li>Stack: Edit stack, Resize, Remove. Auto-rotate and Smart order live in Edit stack.</li>
 * </ul>
 * The resize frame shows only after Resize is tapped; a tap outside it closes it.
 */
public final class FoldWidgetLongPress {

    private FoldWidgetLongPress() { }

    /** Whether a long press on {@code child} gets the popup and pre-drag. */
    public static boolean handles(@NonNull View child, @NonNull DragOptions options) {
        if (options.isAccessibleDrag || options.preDragCondition != null) return false;
        if (!(child instanceof LauncherAppWidgetHostView)
                || child instanceof PendingAppWidgetHostView) {
            return false;
        }
        return child.getTag() instanceof ItemInfo info
                && info.container == Favorites.CONTAINER_DESKTOP;
    }

    /**
     * The pre-drag: popup at once, the drag only once the finger has deliberately moved away
     * from the long-press position, like an app icon's popup ({@code PopupContainerWithArrow}).
     *
     * <p>Fold (Dec 2026): the drag controller's distance adds up every small move of the finger,
     * so natural jitter while holding still crossed the threshold after a moment and the popup
     * vanished, the workspace went spring-loaded and the widget was dropped elsewhere. The
     * straight-line distance from the long-press position is used instead, with the deep
     * shortcut drag threshold (16dp) or 2.5 x touch slop, whichever is larger.
     *
     * <p>Fold (Dec 2026, bundle 2): that alone didn't hold for widget stacks. A stack claims the
     * gesture on ACTION_DOWN (requestDisallowInterceptTouchEvent, so it can page), so the drag
     * layer never intercepted it and the drag controller's "long-press position" was where an
     * earlier gesture had ended: the first jitter measured hundreds of px and started the drag.
     * The drag controller now takes the position from the drag layer's dispatch, which sees
     * every event (LauncherDragController#startDrag).
     */
    @NonNull
    public static DragOptions.PreDragCondition createPreDragCondition(@NonNull Launcher launcher,
            @NonNull LauncherAppWidgetHostView widget) {
        Resources res = launcher.getResources();
        float threshold = Math.max(
                res.getDimensionPixelSize(R.dimen.deep_shortcuts_start_drag_threshold),
                2.5f * android.view.ViewConfiguration.get(launcher).getScaledTouchSlop());
        return new DragOptions.PreDragCondition() {
            private OptionsPopupView<?> mPopup;

            @Override
            public boolean shouldStartDrag(double distanceDragged) {
                // Called with 0 when the pre-drag begins: never a drag on its own (the long-press
                // timeout, or a second long-press callback, only ever opens the popup).
                if (distanceDragged <= 0) return false;
                return launcher.getDragController().getFoldDistanceFromPreDragOrigin() > threshold;
            }

            @Override
            public void onPreDragStart(DropTarget.DragObject dragObject) {
                // The widget stays on screen; the lifted copy shows only once a drag starts.
                widget.setVisibility(View.VISIBLE);
                if (dragObject.dragView != null) dragObject.dragView.setAlpha(0f);
                // Fold: a paging stack claimed the gesture on ACTION_DOWN; hand it back so the
                // drag layer (and its drag controller) sees the rest of it, as upstream does for
                // scrollable widgets in LauncherAppWidgetHostView#onLongClick
                if (widget.getParent() != null) {
                    widget.getParent().requestDisallowInterceptTouchEvent(false);
                }
                mPopup = showPopup(launcher, widget);
            }

            @Override
            public void onPreDragEnd(DropTarget.DragObject dragObject, boolean dragStarted) {
                if (dragStarted) {
                    if (mPopup != null && mPopup.isOpen()) mPopup.close(true);
                    mPopup = null;
                    if (dragObject.dragView != null) dragObject.dragView.setAlpha(1f);
                    widget.setVisibility(View.INVISIBLE);
                    return;
                }
                // Let go in place: the popup stays open for a tap; a tap outside closes it.
                widget.setVisibility(View.VISIBLE);
                mPopup = null;
            }
        };
    }

    /** Shows the popup for {@code view} (a widget or a widget stack); null if it has no items. */
    @Nullable
    public static OptionsPopupView<?> showPopup(@NonNull Launcher launcher, @NonNull View view) {
        if (!view.isAttachedToWindow()) return null;
        List<OptionsPopupView.OptionItem> items = buildItems(launcher, view);
        if (items.isEmpty()) return null;
        Rect bounds = new Rect();
        launcher.getDragLayer().getDescendantRectRelativeToSelf(view, bounds);
        // Anchored to the widget's leading edge like an app icon's popup: above the widget when
        // there's room, else below it.
        int anchor = Math.min(bounds.width(), launcher.getDeviceProfile().iconSizePx);
        boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        if (rtl) {
            bounds.left = bounds.right - anchor;
        } else {
            bounds.right = bounds.left + anchor;
        }
        return OptionsPopupView.show(launcher, new RectF(bounds), items, true);
    }

    @NonNull
    static List<OptionsPopupView.OptionItem> buildItems(@NonNull Launcher launcher,
            @NonNull View view) {
        List<OptionsPopupView.OptionItem> items = new ArrayList<>();
        if (!(view instanceof LauncherAppWidgetHostView widget)
                || !(view.getTag() instanceof ItemInfo info)) {
            return items;
        }
        if (view instanceof WidgetStackView sv) {
            items.add(item(launcher, R.string.fold_widget_stack_edit, R.drawable.ic_edit, v -> {
                WidgetStackEditSheet.show(launcher, sv);
                return true;
            }));
            items.add(resizeItem(launcher, widget));
            addZOrderItems(launcher, view, items); // Fold: DIY free canvas
            items.add(removeItem(launcher, widget, info));
            return items;
        }

        if (isResizable(launcher, widget)) {
            items.add(resizeItem(launcher, widget));
        }
        AppWidgetProviderInfo provider = widget.getAppWidgetInfo();
        if (provider instanceof LauncherAppWidgetProviderInfo lp && lp.isReconfigurable()
                && widget.getAppWidgetId() > 0) {
            items.add(item(launcher, R.string.fold_widget_settings,
                    R.drawable.ic_fold_widget_settings, v -> {
                        launcher.setWaitingForResult(PendingRequestArgs.forWidgetInfo(
                                widget.getAppWidgetId(), /* widgetHandler= */ null, info));
                        launcher.getAppWidgetHolder().startConfigActivity(launcher,
                                widget.getAppWidgetId(),
                                ActivityCodes.REQUEST_RECONFIGURE_APPWIDGET);
                        return true;
                    }));
        }
        // Origami: separate layouts (M4), a linked widget gets its own copy on this screen
        if (app.lawnchair.layouts.MakeSeparate.offers(launcher, widget)) {
            items.add(item(launcher, R.string.sl_make_separate, R.drawable.ic_fold_widget_separate,
                    v -> {
                        AbstractFloatingView.closeAllOpenViews(launcher);
                        widget.post(() -> app.lawnchair.layouts.MakeSeparate.run(launcher, widget));
                        return true;
                    }));
        }
        if (WidgetStackController.isStackTarget(view)) {
            items.add(item(launcher, R.string.fold_widget_stack_create, R.drawable.ic_fold_stack,
                    v -> {
                        WidgetStackController.pickWidgetFor(launcher, view);
                        return true;
                    }));
        }
        // DIY grid: draw a widget's contents smaller or bigger in its cells
        if (app.lawnchair.diy.FineGrid.isOn(launcher)) {
            items.add(item(launcher, R.string.fold_widget_scale, R.drawable.ic_aspect_ratio,
                    v -> {
                        app.lawnchair.diy.ItemResizeSheet.showWidgetSheet(launcher, view);
                        return true;
                    }));
        }
        addZOrderItems(launcher, view, items); // Fold: DIY free canvas
        items.add(removeItem(launcher, widget, info));
        return items;
    }

    /** Fold: Bring to front / Send to back, on a DIY free-canvas page. */
    private static void addZOrderItems(Launcher launcher, View view,
            List<OptionsPopupView.OptionItem> items) {
        // Fold: DIY Home editor with this widget selected (Good Lock quick option)
        if (view.getTag() instanceof ItemInfo di
                && di.container == Favorites.CONTAINER_DESKTOP
                && !app.lawnchair.diy.FoldDiyMode.isActive(launcher)) {
            items.add(item(launcher, R.string.fold_diy_mode, R.drawable.ic_fold_diy_grid,
                    v -> {
                        app.lawnchair.diy.FoldDiyMode.enterAndSelect(launcher, view);
                        return true;
                    }));
        }
        if (!app.lawnchair.diy.FoldZOrder.offers(view)) return;
        items.add(item(launcher, R.string.fold_diy_bring_front, R.drawable.ic_fold_bring_front,
                v -> {
                    app.lawnchair.diy.FoldZOrder.bringToFront(launcher, view);
                    return true;
                }));
        items.add(item(launcher, R.string.fold_diy_send_back, R.drawable.ic_fold_send_back,
                v -> {
                    app.lawnchair.diy.FoldZOrder.sendToBack(launcher, view);
                    return true;
                }));
    }

    private static boolean isResizable(Launcher launcher, LauncherAppWidgetHostView widget) {
        AppWidgetProviderInfo p = widget.getAppWidgetInfo();
        if (p == null) return false;
        if (p.resizeMode != AppWidgetProviderInfo.RESIZE_NONE) return true;
        try {
            return PreferenceCacheExtensionsKt.firstCached(
                    PreferenceManager2.getInstance(launcher).getForceWidgetResize());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static OptionsPopupView.OptionItem resizeItem(Launcher launcher,
            LauncherAppWidgetHostView widget) {
        return item(launcher, R.string.fold_widget_resize, R.drawable.ic_fold_widget_resize, v -> {
            // After the popup has closed, so the frame isn't closed with it.
            widget.post(() -> showResizeFrame(widget));
            return true;
        });
    }

    /** Shows the resize frame on {@code widget} (Resize in the popup). */
    public static void showResizeFrame(@NonNull LauncherAppWidgetHostView widget) {
        if (!widget.isAttachedToWindow()) return;
        CellLayout cl = WidgetStackController.parentCellLayout(widget);
        if (cl != null) AppWidgetResizeFrame.showForWidget(widget, cl);
    }

    private static OptionsPopupView.OptionItem removeItem(Launcher launcher,
            LauncherAppWidgetHostView widget, ItemInfo info) {
        return item(launcher, R.string.fold_widget_remove, R.drawable.ic_fold_widget_remove, v -> {
            AbstractFloatingView.closeAllOpenViews(launcher);
            launcher.removeItem(widget, info, true, "removed from the widget long-press popup");
            return true;
        });
    }

    private static OptionsPopupView.OptionItem item(Launcher launcher, int labelRes, int iconRes,
            View.OnLongClickListener click) {
        Drawable icon = ContextCompat.getDrawable(launcher, iconRes);
        return new OptionsPopupView.OptionItem(launcher.getString(labelRes), icon,
                StatsLogManager.LauncherEvent.IGNORE, click);
    }
}
