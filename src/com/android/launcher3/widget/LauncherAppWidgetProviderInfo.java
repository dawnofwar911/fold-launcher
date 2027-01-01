package com.android.launcher3.widget;

import static com.android.launcher3.InvariantDeviceProfile.TYPE_PHONE;

import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Parcel;
import android.os.UserHandle;

import androidx.annotation.Nullable;

import com.android.launcher3.DeviceProfile;
import com.android.launcher3.Flags;
import com.android.launcher3.InvariantDeviceProfile;
import com.android.launcher3.LauncherAppState;
import com.android.launcher3.Utilities;
import com.android.launcher3.icons.IconCache;
import com.android.launcher3.icons.cache.BaseIconCache;
import com.android.launcher3.icons.cache.CachedObject;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;

/**
 * This class is a thin wrapper around the framework AppWidgetProviderInfo class. This class affords
 * a common object for describing both framework provided AppWidgets as well as custom widgets
 * (who's implementation is owned by the launcher). This object represents a widget type / class,
 * as opposed to a widget instance, and so should not be confused with {@link LauncherAppWidgetInfo}
 */
public class LauncherAppWidgetProviderInfo extends AppWidgetProviderInfo implements CachedObject {

    public static final String CLS_CUSTOM_WIDGET_PREFIX = "#custom-widget-";

    /**
     * The desired number of cells that this widget occupies horizontally in
     * {@link com.android.launcher3.CellLayout}.
     */
    public int spanX;

    /**
     * The desired number of cells that this widget occupies vertically in
     * {@link com.android.launcher3.CellLayout}.
     */
    public int spanY;

    /**
     * The minimum number of cells that this widget can occupy horizontally in
     * {@link com.android.launcher3.CellLayout}.
     */
    public int minSpanX;

    /**
     * The minimum number of cells that this widget can occupy vertically in
     * {@link com.android.launcher3.CellLayout}.
     */
    public int minSpanY;

    /**
     * The maximum number of cells that this widget can occupy horizontally in
     * {@link com.android.launcher3.CellLayout}.
     */
    public int maxSpanX;

    /**
     * The maximum number of cells that this widget can occupy vertically in
     * {@link com.android.launcher3.CellLayout}.
     */
    public int maxSpanY;

    protected boolean mIsMinSizeFulfilled;

    private PackageManager mPM;

    public static LauncherAppWidgetProviderInfo fromProviderInfo(Context context,
            AppWidgetProviderInfo info) {
        final LauncherAppWidgetProviderInfo launcherInfo;
        if (info instanceof LauncherAppWidgetProviderInfo) {
            launcherInfo = (LauncherAppWidgetProviderInfo) info;
        } else {

            // In lieu of a public super copy constructor, we first write the AppWidgetProviderInfo
            // into a parcel, and then construct a new LauncherAppWidgetProvider info from the
            // associated super parcel constructor. This allows us to copy non-public members without
            // using reflection.
            Parcel p = Parcel.obtain();
            info.writeToParcel(p, 0);
            p.setDataPosition(0);
            launcherInfo = new LauncherAppWidgetProviderInfo(p);
            p.recycle();
        }
        launcherInfo.initSpans(context, LauncherAppState.getIDP(context));
        return launcherInfo;
    }

    protected LauncherAppWidgetProviderInfo() {}

    protected LauncherAppWidgetProviderInfo(Parcel in) {
        super(in);
    }

    public void initSpans(Context context, InvariantDeviceProfile idp) {
        mPM = context.getApplicationContext().getPackageManager();
        int minSpanX = 0;
        int minSpanY = 0;
        // Origami: separate layouts (M2), a widget may grow to the larger screen's grid and takes
        // a default size that fits the smaller one; both are inv's grid while off
        final int[] largest = app.lawnchair.layouts.SeparateLayouts.largestHomeGrid(context, idp);
        final int[] smallest = app.lawnchair.layouts.SeparateLayouts.smallestHomeGrid(context, idp);
        int maxSpanX = largest[0];
        int maxSpanY = largest[1];
        int spanX = 0;
        int spanY = 0;

        Point cellSize = new Point();
        for (DeviceProfile dp : idp.supportedProfiles) {
            // On phones we no longer support regular landscape, only fixed landscape for this
            // reason we don't need to take regular landscape into account in phones
            if (Flags.oneGridSpecs() && dp.inv.deviceType == TYPE_PHONE
                    && dp.inv.isFixedLandscape != dp.getDeviceProperties().isLandscape()) {
                continue;
            }

            dp.getCellSize(cellSize);
            Rect widgetPadding = dp.widgetPadding;
            // Fold: DIY fine grid, the exact sub-cell (pitch - border), which can be <= 0 at 24x
            float cellW = cellSize.x;
            float cellH = cellSize.y;
            if (idp.foldGridMultiplier > 1) {
                android.graphics.PointF pitch = dp.getFoldPitch();
                cellW = pitch.x - dp.cellLayoutBorderSpacePx.x;
                cellH = pitch.y - dp.cellLayoutBorderSpacePx.y;
            }

            minSpanX = Math.max(minSpanX,
                    getSpanX(widgetPadding, minResizeWidth, dp.cellLayoutBorderSpacePx.x,
                            cellW));
            minSpanY = Math.max(minSpanY,
                    getSpanY(widgetPadding, minResizeHeight, dp.cellLayoutBorderSpacePx.y,
                            cellH));

            if (Utilities.ATLEAST_S) {
                if (maxResizeWidth > 0) {
                    maxSpanX = Math.min(maxSpanX, getSpanX(widgetPadding, maxResizeWidth,
                        dp.cellLayoutBorderSpacePx.x, cellW));
                }
                if (maxResizeHeight > 0) {
                    maxSpanY = Math.min(maxSpanY, getSpanY(widgetPadding, maxResizeHeight,
                        dp.cellLayoutBorderSpacePx.y, cellH));
                }
            }

            spanX = Math.max(spanX,
                    getSpanX(widgetPadding, minWidth, dp.cellLayoutBorderSpacePx.x,
                            cellW));
            spanY = Math.max(spanY,
                    getSpanY(widgetPadding, minHeight, dp.cellLayoutBorderSpacePx.y,
                            cellH));
        }

        // Fold: DIY fine grid. Spans here count sub-cells (N per visible cell). The default size
        // and the largest size are kept to whole cells, the same area the widget gets with the
        // fine grid off: a max size rounded up to the next sub-cell instead of the next cell made
        // widgets (and the widget stacks that letterbox them at their max size) shorter than
        // before the grid was switched on. Only the smallest size gets sub-cell precision.
        final int foldM = Math.max(1, idp.foldGridMultiplier);
        if (foldM > 1) {
            spanX = foldWholeCells(spanX, foldM, smallest[0]);
            spanY = foldWholeCells(spanY, foldM, smallest[1]);
            if (maxSpanX < largest[0]) {
                maxSpanX = foldWholeCells(maxSpanX, foldM, largest[0]);
            }
            if (maxSpanY < largest[1]) {
                maxSpanY = foldWholeCells(maxSpanY, foldM, largest[1]);
            }
        }

        if (Utilities.ATLEAST_S) {
            // Ensures maxSpan >= minSpan
            maxSpanX = Math.max(maxSpanX, minSpanX);
            maxSpanY = Math.max(maxSpanY, minSpanY);

            // Use targetCellWidth/Height if it is within the min/max ranges.
            // Otherwise, use the span of minWidth/Height.
            // Fold: targetCellWidth/Height are whole cells; in sub-cells with the fine grid on
            int targetX = targetCellWidth * foldM;
            int targetY = targetCellHeight * foldM;
            if (targetX >= minSpanX && targetX <= maxSpanX
                    && targetY >= minSpanY && targetY <= maxSpanY) {
                spanX = targetX;
                spanY = targetY;
            }
        }

        // If minSpanX/Y > spanX/Y, ignore the minSpanX/Y to match the behavior described in
        // minResizeWidth & minResizeHeight Android documentation. See
        // https://developer.android.com/reference/android/appwidget/AppWidgetProviderInfo
        this.minSpanX = Math.min(spanX, minSpanX);
        this.minSpanY = Math.min(spanY, minSpanY);
        this.maxSpanX = maxSpanX;
        this.maxSpanY = maxSpanY;
        this.mIsMinSizeFulfilled = Math.min(spanX, minSpanX) <= smallest[0]
            && Math.min(spanY, minSpanY) <= smallest[1];
        // Ensures the default span X and span Y will not exceed the current grid size.
        this.spanX = Math.min(spanX, smallest[0]);
        this.spanY = Math.min(spanY, smallest[1]);
    }

    /**
     * Returns {@code true} if the widget's minimum size requirement can be fulfilled in the device
     * grid setting, {@link InvariantDeviceProfile}, that was passed in
     * {@link #initSpans(Context, InvariantDeviceProfile)}.
     */
    public boolean isMinSizeFulfilled() {
        return mIsMinSizeFulfilled;
    }

    /** Fold: DIY fine grid, {@code span} sub-cells rounded up to whole cells of {@code m}. */
    private static int foldWholeCells(int span, int m, int limit) {
        if (span <= 0) return span;
        return Math.min(limit, ((span + m - 1) / m) * m);
    }

    private int getSpanX(Rect widgetPadding, int widgetWidth, int cellSpacing, float cellWidth) {
        return getSpan(widgetPadding.left + widgetPadding.right,
                widgetWidth, cellSpacing, cellWidth);
    }

    private int getSpanY(Rect widgetPadding, int widgetHeight, int cellSpacing, float cellHeight) {
        return getSpan(widgetPadding.top + widgetPadding.bottom, widgetHeight,
                cellSpacing, cellHeight);
    }

    /**
     * Solving the equation:
     *   n * cellSize + (n - 1) * cellSpacing - widgetPadding = widgetSize
     */
    private int getSpan(int widgetPadding, int widgetSize, int cellSpacing, float cellSize) {
        // Fold: a hair of tolerance so float sub-cell pitches don't round 24.0001 up to 25
        return Math.max(1, (int) Math.ceil(
                (widgetSize + widgetPadding + cellSpacing) / (cellSize + cellSpacing) - 1e-3f));
    }

    @Override
    public CharSequence getLabel() {
        return super.loadLabel(mPM);
    }

    public Point getMinSpans() {
        return new Point((resizeMode & RESIZE_HORIZONTAL) != 0 ? minSpanX : -1,
                (resizeMode & RESIZE_VERTICAL) != 0 ? minSpanY : -1);
    }

    public boolean isCustomWidget() {
        return provider.getClassName().startsWith(CLS_CUSTOM_WIDGET_PREFIX);
    }

    public int getWidgetFeatures() {
        if (!Utilities.ATLEAST_P) return 0;
        return widgetFeatures;
    }

    public boolean isReconfigurable() {
        return Utilities.ATLEAST_P && configure != null && (getWidgetFeatures() & WIDGET_FEATURE_RECONFIGURABLE) != 0;
    }

    public boolean isConfigurationOptional() {
        return Utilities.ATLEAST_S && isReconfigurable()
                && (getWidgetFeatures() & WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0;
    }

    @Override
    public final ComponentName getComponent() {
        return provider;
    }

    @Override
    public final UserHandle getUser() {
        return getProfile();
    }

    @Override
    public Drawable getFullResIcon(BaseIconCache cache) {
        if (Utilities.ATLEAST_S) {
            return cache.getFullResIcon(getActivityInfo());
        } else {
            return cache.getFullResIcon(provider.getPackageName());
        }
    }

    @Nullable
    @Override
    public ApplicationInfo getApplicationInfo() {
        if (Utilities.ATLEAST_S) {
            return getActivityInfo().applicationInfo;
        }
        try {
            return mPM.getApplicationInfo(provider.getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }
}
