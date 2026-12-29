package app.lawnchair.widgetstack;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.graphics.DragPreviewProvider;
import com.android.launcher3.views.ActivityContext;

/**
 * Fold: drag preview for a {@link WidgetStackView} and for home screen widgets.
 *
 * <p>A normal widget is lifted by moving its live view into the drag view. A stack is a frame of
 * several widget views with its own clipping, paging and edit hint, and moving it re-laid it out
 * smaller and offset from the finger. Instead the stack is drawn once into a bitmap at exactly the
 * size it shows on screen, and the drag view is placed over it, so the preview sits where the
 * stack is and the touch point stays under the finger.
 *
 * <p>The long press itself (popup, pre-drag) is {@link FoldWidgetLongPress}.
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
}
