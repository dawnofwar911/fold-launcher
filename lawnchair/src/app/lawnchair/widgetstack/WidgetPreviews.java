package app.lawnchair.widgetstack;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.Utilities;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo;

/**
 * Fold: a widget's picker preview as a view (its preview layout, or its preview image), shown in
 * the add-to-stack picker and over a widget just added to a stack until its content arrives.
 */
public final class WidgetPreviews {

    private static final String TAG = "WidgetPreviews";

    private WidgetPreviews() { }

    /** Whether {@code info} has a preview of its own (layout or image). */
    public static boolean hasPreview(@NonNull LauncherAppWidgetProviderInfo info) {
        return (Utilities.ATLEAST_S && info.previewLayout != Resources.ID_NULL)
                || info.previewImage != 0;
    }

    /**
     * The preview of {@code info}, or null when it has none. {@code widthPx}/{@code heightPx} are
     * the size it will be shown at (0 if unknown), used to lay a preview layout out.
     */
    @Nullable
    public static View createPreviewView(@NonNull Context context,
            @NonNull LauncherAppWidgetProviderInfo info, int widthPx, int heightPx) {
        try {
            if (Utilities.ATLEAST_S && info.previewLayout != Resources.ID_NULL
                    && info.provider != null) {
                LauncherAppWidgetHostView host = new LauncherAppWidgetHostView(context) {
                    @Override
                    protected boolean shouldAllowDirectClick() {
                        return false;
                    }
                };
                host.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                host.setAppWidget(/* appWidgetId= */ -1, info);
                host.updateAppWidget(new RemoteViews(info.provider.getPackageName(),
                        info.previewLayout));
                return host;
            }
            Drawable d = info.loadPreviewImage(context, 0);
            if (d != null) {
                ImageView image = new ImageView(context);
                image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                image.setImageDrawable(d);
                return image;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Couldn't load the preview of " + info.provider, e);
        }
        return null;
    }
}
