package app.lawnchair.widgetstack;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.AppWidgetResizeFrame;
import com.android.launcher3.CellLayout;
import com.android.launcher3.DropTarget;
import com.android.launcher3.Launcher;
import com.android.launcher3.R;
import com.android.launcher3.dragndrop.DragOptions;
import com.android.launcher3.graphics.DragPreviewProvider;
import com.android.launcher3.views.ActivityContext;

/**
 * Fold: drag preview and long-press handling for a {@link WidgetStackView}.
 *
 * <p>A normal widget is lifted by moving its live view into the drag view. A stack is a frame of
 * several widget views with its own clipping, paging and edit hint, and moving it re-laid it out
 * smaller and offset from the finger. Instead the stack is drawn once into a bitmap at exactly the
 * size it shows on screen, and the drag view is placed over it, so the preview sits where the
 * stack is and the touch point stays under the finger.
 *
 * <p>The long press is a pre-drag, like an app icon's: nothing changes on screen (no spring-loaded
 * zoom-out) until the finger moves past the drag threshold. Let go before that and the stack menu
 * and resize frame show in place.
 */
public class WidgetStackDragPreview extends DragPreviewProvider {

    public WidgetStackDragPreview(@NonNull View stack) {
        super(stack);
    }

    @Override
    public Drawable createDrawable() {
        int w = Math.max(1, mView.getWidth());
        int h = Math.max(1, mView.getHeight());
        float viewScale = mView.getScaleX();
        int bw = Math.max(1, Math.round(w * viewScale));
        int bh = Math.max(1, Math.round(h * viewScale));
        Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(bw / (float) w, bh / (float) h);
        mView.draw(c);
        BitmapDrawable d = new BitmapDrawable(mView.getResources(), b);
        d.setBounds(0, 0, bw, bh);
        return d;
    }

    @Nullable
    @Override
    public View getContentView() {
        return null;
    }

    @Override
    public float getScaleAndPosition(Drawable preview, int[] outPos) {
        // Scale of the stack in the drag layer, including its own (fit-to-cell) scale; the bitmap
        // already has the stack's own scale drawn in, so only the parents' scale is left.
        float total = ActivityContext.lookupContext(mView.getContext())
                .getDragLayer().getLocationInDragLayer(mView, outPos);
        float own = mView.getScaleX() == 0f ? 1f : mView.getScaleX();
        float scale = total / own;
        // The drag view scales about its centre: offset it so its scaled box covers the stack.
        int w = preview.getIntrinsicWidth();
        int h = preview.getIntrinsicHeight();
        outPos[0] = Math.round(outPos[0] - (w - scale * w) / 2f);
        outPos[1] = Math.round(outPos[1] - (h - scale * h) / 2f);
        return scale;
    }

    /** Long press on a stack: show the menu on release, start the drag only once it moves. */
    @NonNull
    public static DragOptions.PreDragCondition createPreDragCondition(@NonNull Launcher launcher,
            @NonNull WidgetStackView stack) {
        Resources res = launcher.getResources();
        float threshold = res.getDimensionPixelSize(R.dimen.deep_shortcuts_start_drag_threshold);
        return new DragOptions.PreDragCondition() {
            @Override
            public boolean shouldStartDrag(double distanceDragged) {
                return distanceDragged > threshold;
            }

            @Override
            public void onPreDragStart(DropTarget.DragObject dragObject) {
                // Keep the stack itself on screen; the preview stays hidden until a real drag.
                stack.setVisibility(View.VISIBLE);
                if (dragObject.dragView != null) dragObject.dragView.setAlpha(0f);
            }

            @Override
            public void onPreDragEnd(DropTarget.DragObject dragObject, boolean dragStarted) {
                if (dragStarted) {
                    if (dragObject.dragView != null) dragObject.dragView.setAlpha(1f);
                    stack.setVisibility(View.INVISIBLE);
                    return;
                }
                stack.setVisibility(View.VISIBLE);
                stack.post(() -> showMenuInPlace(launcher, stack));
            }
        };
    }

    private static void showMenuInPlace(@NonNull Launcher launcher, @NonNull WidgetStackView stack) {
        if (!stack.isAttachedToWindow()) return;
        if (AbstractFloatingView.getTopOpenViewWithType(launcher,
                AbstractFloatingView.TYPE_ALL
                        & ~AbstractFloatingView.TYPE_LISTENER
                        & ~AbstractFloatingView.TYPE_SNACKBAR
                        & ~AbstractFloatingView.TYPE_DISCOVERY_BOUNCE) != null) {
            return;
        }
        CellLayout cl = WidgetStackController.parentCellLayout(stack);
        if (cl != null) {
            // Same as letting go of a normal widget in place: the resize frame shows.
            AppWidgetResizeFrame.showForWidget(stack, cl);
        }
        stack.post(() -> {
            if (stack.isAttachedToWindow()) WidgetStackController.showMenu(launcher, stack);
        });
    }
}
