/*
 * Copyright (C) 2008 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3;

import static android.view.MotionEvent.ACTION_DOWN;

import static com.android.launcher3.CellLayout.FOLDER;
import static com.android.launcher3.CellLayout.HOTSEAT;
import static com.android.launcher3.CellLayout.WORKSPACE;
import static com.android.launcher3.util.MultiTranslateDelegate.INDEX_BUBBLE_ADJUSTMENT_ANIM;
import static com.android.launcher3.util.MultiTranslateDelegate.INDEX_WIDGET_CENTERING;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.os.Trace;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import com.android.launcher3.CellLayout.ContainerType;
import com.android.launcher3.celllayout.CellLayoutLayoutParams;
import com.android.launcher3.folder.FolderIcon;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.NavigableAppWidgetHostView;
import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;

import app.lawnchair.preferences2.PreferenceManager2;

public class ShortcutAndWidgetContainer extends ViewGroup implements FolderIcon.FolderIconParent {
    static final String TAG = "ShortcutAndWidgetContainer";

    // These are temporary variables to prevent having to allocate a new object just
    // to
    // return an (x, y) value from helper functions. Do NOT use them to maintain
    // other state.
    private final int[] mTmpCellXY = new int[2];

    @ContainerType
    private final int mContainerType;
    private final WallpaperManager mWallpaperManager;

    private int mCellWidth;
    private int mCellHeight;
    private Point mBorderSpace;

    private int mCountX;
    private int mCountY;

    private final ActivityContext mActivity;
    private boolean mInvertIfRtl = false;
    public boolean mHasOnLayoutBeenCalled = false;

    private final PreferenceManager2 mPreferenceManager2;
    @Nullable
    private TranslationProvider mTranslationProvider = null;

    public ShortcutAndWidgetContainer(Context context, @ContainerType int containerType) {
        super(context);
        mActivity = ActivityContext.lookupContext(context);
        mWallpaperManager = WallpaperManager.getInstance(context);
        mContainerType = containerType;
        setClipChildren(false);
        mPreferenceManager2 = PreferenceManager2.getInstance(context);
    }

    // Origami: hint on an empty home screen (one page, nothing on it)
    @Nullable private app.lawnchair.views.OrigamiEmptyHomeHint mEmptyHomeHint;

    @Override
    protected void dispatchDraw(android.graphics.Canvas canvas) {
        super.dispatchDraw(canvas);
        if (mContainerType == WORKSPACE && getChildCount() == 0) {
            try {
                if (mEmptyHomeHint == null) {
                    mEmptyHomeHint = new app.lawnchair.views.OrigamiEmptyHomeHint(this);
                }
                mEmptyHomeHint.draw(canvas);
            } catch (RuntimeException ignored) {
                // A hint is never worth a crash
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        boolean mAllowWidgetOverlap = PreferenceCacheExtensionsKt.firstCached(mPreferenceManager2.getAllowWidgetOverlap())
                || mFoldFreeCanvas; // Fold: DIY free canvas
        setClipChildren(!mAllowWidgetOverlap);
        setClipToPadding(!mAllowWidgetOverlap);
        setClipToOutline(!mAllowWidgetOverlap);
    }

    public void setCellDimensions(int cellWidth, int cellHeight, int countX, int countY,
            Point borderSpace) {
        mCellWidth = cellWidth;
        mCellHeight = cellHeight;
        mCountX = countX;
        mCountY = countY;
        mBorderSpace = borderSpace;
    }

    // Fold: DIY fine grid. The exact sub-cell pitch (0 = whole-cell layout as upstream), and
    // whether this page is a free canvas (items may overlap: top-most first, nothing clipped).
    private float mFoldPitchX = 0f;
    private float mFoldPitchY = 0f;
    private boolean mFoldFreeCanvas = false;

    /** Fold: lays children out from the exact sub-cell pitch; 0 turns it off. */
    public void setFoldPitch(float pitchX, float pitchY) {
        mFoldPitchX = pitchX;
        mFoldPitchY = pitchY;
    }

    /** Fold: free canvas (DIY) - overlapping items, the one on top is hit first. */
    public void setFoldFreeCanvas(boolean free) {
        if (mFoldFreeCanvas == free) return;
        mFoldFreeCanvas = free;
        boolean overlap = free || PreferenceCacheExtensionsKt.firstCached(
                mPreferenceManager2.getAllowWidgetOverlap());
        setClipChildren(!overlap);
        setClipToPadding(!overlap);
        setClipToOutline(!overlap);
    }

    /**
     * Fold: moves {@code child} to {@code index} in the drawing (and touch) order without
     * detaching it from the window, so widgets don't reload. Higher index = on top.
     */
    public void foldMoveChildTo(View child, int index) {
        int from = indexOfChild(child);
        if (from < 0) return;
        index = Math.max(0, Math.min(index, getChildCount() - 1));
        if (from == index) return;
        detachViewFromParent(from);
        attachViewToParent(child, index, child.getLayoutParams());
        invalidate();
    }

    /**
     * Fold: the widget's draw scale, per axis when DIY "scale to fit" keeps its layout box
     * (see {@link app.lawnchair.diy.FoldItemStyles#fitWidgetScale}): its cells' size comes from
     * the layout params, which follow the resize frame live.
     */
    private PointF foldWidgetScale(View child, CellLayoutLayoutParams lp) {
        ItemInfo info = (ItemInfo) child.getTag();
        PointF base = mActivity.getDeviceProfile().getAppWidgetScale(info);
        if (mContainerType != WORKSPACE || mBorderSpace == null) return base;
        float cellW, cellH;
        if (mFoldPitchX > 0 && mFoldPitchY > 0) {
            cellW = lp.cellHSpan * mFoldPitchX - mBorderSpace.x;
            cellH = lp.cellVSpan * mFoldPitchY - mBorderSpace.y;
        } else {
            cellW = lp.cellHSpan * mCellWidth + (lp.cellHSpan - 1) * mBorderSpace.x;
            cellH = lp.cellVSpan * mCellHeight + (lp.cellVSpan - 1) * mBorderSpace.y;
        }
        PointF fit = app.lawnchair.diy.FoldItemStyles.fitWidgetScale(info, base, cellW, cellH);
        // Fold (1 Jan 2027, Health on the cover): cells below the provider's minimum size (a DIY
        // resize past it) get the widget laid out at its minimum and drawn scaled to fit, as the
        // provider is told (WidgetSizeHandler); below it, Health drew only its loading layout
        if (child instanceof LauncherAppWidgetHostView hv && fit.x > 0f && fit.y > 0f
                && hv.getAppWidgetInfo() != null
                && !(hv.getAppWidgetInfo() instanceof com.android.launcher3.widget.LauncherAppWidgetProviderInfo li
                        && li.isCustomWidget())) {
            android.appwidget.AppWidgetProviderInfo pi = hv.getAppWidgetInfo();
            int minW = app.lawnchair.foldmotion.WidgetContent.providerMinPx(pi.minWidth,
                    pi.minResizeWidth,
                    (pi.resizeMode & android.appwidget.AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0);
            int minH = app.lawnchair.foldmotion.WidgetContent.providerMinPx(pi.minHeight,
                    pi.minResizeHeight,
                    (pi.resizeMode & android.appwidget.AppWidgetProviderInfo.RESIZE_VERTICAL) != 0);
            float k = app.lawnchair.foldmotion.WidgetContent.minFitScale(
                    cellW / fit.x, cellH / fit.y, minW, minH);
            if (k < 1f) return new PointF(fit.x * k, fit.y * k);
        }
        return fit;
    }

    private void foldSetupLp(CellLayoutLayoutParams lp, float scaleX, float scaleY,
            @Nullable android.graphics.Rect inset) {
        if (mFoldPitchX > 0 && mFoldPitchY > 0 && mBorderSpace != null) {
            lp.setupFoldPitch(mFoldPitchX, mFoldPitchY, invertLayoutHorizontally(), mCountX,
                    scaleX, scaleY, mBorderSpace, inset);
        } else if (inset == null && scaleX == 1f && scaleY == 1f) {
            lp.setup(mCellWidth, mCellHeight, invertLayoutHorizontally(), mCountX, mCountY,
                    mBorderSpace);
        } else {
            lp.setup(mCellWidth, mCellHeight, invertLayoutHorizontally(), mCountX, mCountY,
                    scaleX, scaleY, mBorderSpace, inset);
        }
    }

    public View getChildAt(int cellX, int cellY) {
        final int count = getChildCount();
        if (mFoldFreeCanvas) {
            // Fold: free canvas, the visible item on top at that cell
            for (int i = count - 1; i >= 0; i--) {
                View child = getChildAt(i);
                if (child.getVisibility() != VISIBLE) continue;
                CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
                if ((lp.getCellX() <= cellX) && (cellX < lp.getCellX() + lp.cellHSpan)
                        && (lp.getCellY() <= cellY) && (cellY < lp.getCellY() + lp.cellVSpan)) {
                    return child;
                }
            }
            return null;
        }
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();

            if ((lp.getCellX() <= cellX) && (cellX < lp.getCellX() + lp.cellHSpan)
                    && (lp.getCellY() <= cellY) && (cellY < lp.getCellY() + lp.cellVSpan)) {
                return child;
            }
        }
        return null;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int count = getChildCount();

        int widthSpecSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightSpecSize = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(widthSpecSize, heightSpecSize);

        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                measureChild(child);
            }
        }
    }

    /**
     * Adds view to Layout a new position and it does not trigger a layout request.
     * For more information check documentation for
     * {@code ViewGroup#addViewInLayout(View, int, LayoutParams, boolean)}
     *
     * @param child view to be added
     * @return true if the child was added, false otherwise
     */
    public boolean addViewInLayout(View child, LayoutParams layoutParams) {
        return super.addViewInLayout(child, -1, layoutParams, true);
    }

    public void setupLp(View child) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        if (child instanceof NavigableAppWidgetHostView) {
            DeviceProfile profile = mActivity.getDeviceProfile();
            final PointF appWidgetScale = foldWidgetScale(child, lp); // Fold: DIY scale to fit
            foldSetupLp(lp, appWidgetScale.x, appWidgetScale.y, profile.widgetPadding); // Fold
        } else {
            foldSetupLp(lp, 1f, 1f, null); // Fold: DIY fine grid pitch
        }
    }

    // Set whether or not to invert the layout horizontally if the layout is in RTL
    // mode.
    public void setInvertIfRtl(boolean invert) {
        mInvertIfRtl = invert;
    }

    public int getCellContentHeight() {
        return Math.min(getMeasuredHeight(),
                mActivity.getDeviceProfile().getCellContentHeight(mContainerType));
    }

    public void measureChild(View child) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        final DeviceProfile dp = mActivity.getDeviceProfile();

        if (child instanceof NavigableAppWidgetHostView) {
            final PointF appWidgetScale = foldWidgetScale(child, lp); // Fold: DIY scale to fit
            foldSetupLp(lp, appWidgetScale.x, appWidgetScale.y, dp.widgetPadding); // Fold
        } else if (isChildQsb(child)) {
            foldSetupLp(lp, 1f, 1f, null); // Fold: DIY fine grid pitch
            // No need to add padding for Qsb, which is either Smartspace (actual or
            // preview), or
            // QsbContainerView.
        } else {
            foldSetupLp(lp, 1f, 1f, null); // Fold: DIY fine grid pitch
            // Center the icon/folder
            int cHeight = getCellContentHeight();
            int cellPaddingY = dp.cellYPaddingPx >= 0 && mContainerType == WORKSPACE
                    ? dp.cellYPaddingPx
                    : (int) Math.max(0, ((lp.height - cHeight) / 2f));
            // Fold: DIY grid. An icon bigger or smaller than one cell (its own size, a label
            // turned off, or a footprint of more or fewer sub-cells) is centred in its area.
            if (mContainerType == WORKSPACE) {
                int foldContent = foldContentHeight(child, dp);
                if (foldContent > 0) {
                    cellPaddingY = (int) Math.max(0, (lp.height - foldContent) / 2f);
                }
            }

            // No need to add padding when cell layout border spacing is present.
            boolean noPaddingX = (dp.cellLayoutBorderSpacePx.x > 0 && mContainerType == WORKSPACE)
                    || (dp.folderCellLayoutBorderSpacePx.x > 0 && mContainerType == FOLDER)
                    || (dp.hotseatBorderSpace > 0 && mContainerType == HOTSEAT);
            int cellPaddingX = noPaddingX
                    ? 0
                    : mContainerType == WORKSPACE
                            ? dp.workspaceCellPaddingXPx
                            : (int) (dp.edgeMarginPx / 2f);
            child.setPadding(cellPaddingX, cellPaddingY, cellPaddingX, 0);
        }
        int childWidthMeasureSpec = MeasureSpec.makeMeasureSpec(lp.width, MeasureSpec.EXACTLY);
        int childheightMeasureSpec = MeasureSpec.makeMeasureSpec(lp.height, MeasureSpec.EXACTLY);
        child.measure(childWidthMeasureSpec, childheightMeasureSpec);
    }

    /**
     * Fold: the height of an icon's content when the DIY grid changes it (per-item size, label
     * off, or a footprint other than one cell), or 0 to keep the regular padding.
     */
    private int foldContentHeight(View child, DeviceProfile dp) {
        int m = Math.max(1, dp.inv.foldGridMultiplier);
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        if (child instanceof BubbleTextView btv) {
            boolean label = btv.shouldTextBeVisible();
            boolean resized = btv.getIconSize() != dp.iconSizePx;
            if (!resized && label && lp.cellVSpan == m) return 0;
            int text = label ? Utilities.calculateTextHeight(dp.iconTextSizePx) : 0;
            return btv.getIconSize() + (label ? dp.iconDrawablePaddingPx + text : 0);
        }
        if (child instanceof com.android.launcher3.folder.FolderIcon fi) {
            if (fi.getTextVisible() && lp.cellVSpan == m) return 0;
            int text = fi.getTextVisible() ? Utilities.calculateTextHeight(dp.iconTextSizePx) : 0;
            return dp.folderIconSizePx + (text > 0 ? dp.iconDrawablePaddingPx + text : 0);
        }
        return 0;
    }

    private boolean isChildQsb(View child) {
        return child.getId() == R.id.search_container_workspace;
    }

    public boolean invertLayoutHorizontally() {
        return mInvertIfRtl && Utilities.isRtl(getResources());
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        Trace.beginSection("ShortcutAndWidgetConteiner#onLayout");
        mHasOnLayoutBeenCalled = true; // b/349929393 - is the required call to onLayout not done?
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            if (child.getVisibility() != GONE) {
                layoutChild(child);
            }
        }
        Trace.endSection();
    }

    /**
     * Core logic to layout a child for this ViewGroup.
     */
    public void layoutChild(View child) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        if (child instanceof NavigableAppWidgetHostView) {
            NavigableAppWidgetHostView nahv = (NavigableAppWidgetHostView) child;

            // Scale and center the widget to fit within its cells.
            DeviceProfile profile = mActivity.getDeviceProfile();
            final PointF appWidgetScale = foldWidgetScale(child, lp); // Fold: DIY scale to fit
            float scaleX = appWidgetScale.x;
            float scaleY = appWidgetScale.y;

            nahv.setScaleToFit(Math.min(scaleX, scaleY));
            nahv.getTranslateDelegate().setTranslation(INDEX_WIDGET_CENTERING,
                    -(lp.width - (lp.width * scaleX)) / 2.0f,
                    -(lp.height - (lp.height * scaleY)) / 2.0f);
        }

        int childLeft = lp.x;
        int childTop = lp.y;

        // We want to get the layout position of the widget, but layout() is a final
        // function in
        // ViewGroup which makes it impossible to be overridden. Overriding onLayout()
        // will have no
        // effect since it will not be called when the transition is enabled. The only
        // possible
        // solution here seems to be sending the positions when CellLayout is laying out
        // the views
        if (child instanceof LauncherAppWidgetHostView widgetView
                && widgetView.getCellChildViewPreLayoutListener() != null) {
            widgetView.getCellChildViewPreLayoutListener().notifyBoundChangeOnPreLayout(child,
                    childLeft, childTop, childLeft + lp.width, childTop + lp.height);
        }
        child.layout(childLeft, childTop, childLeft + lp.width, childTop + lp.height);
        if (mTranslationProvider != null) {
            final float tx = mTranslationProvider.getTranslationX(lp.getCellX());
            if (child instanceof Reorderable) {
                ((Reorderable) child).getTranslateDelegate()
                        .getTranslationX(INDEX_BUBBLE_ADJUSTMENT_ANIM)
                        .setValue(tx);
            } else {
                child.setTranslationX(tx);
            }
        }

        if (lp.dropped) {
            lp.dropped = false;

            final int[] cellXY = mTmpCellXY;
            getLocationOnScreen(cellXY);
            mWallpaperManager.sendWallpaperCommand(getWindowToken(),
                    WallpaperManager.COMMAND_DROP,
                    cellXY[0] + childLeft + lp.width / 2,
                    cellXY[1] + childTop + lp.height / 2, 0, null);
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ev.getAction() == ACTION_DOWN && getAlpha() == 0) {
            // Dont let children handle touch, if we are not visible.
            return true;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean shouldDelayChildPressedState() {
        return false;
    }

    @Override
    public void requestChildFocus(View child, View focused) {
        super.requestChildFocus(child, focused);
        if (child != null) {
            Rect r = new Rect();
            child.getDrawingRect(r);
            requestRectangleOnScreen(r);
        }
    }

    @Override
    public void cancelLongPress() {
        super.cancelLongPress();

        // Cancel long press for all children
        final int count = getChildCount();
        for (int i = 0; i < count; i++) {
            final View child = getChildAt(i);
            child.cancelLongPress();
        }
    }

    @Override
    public void drawFolderLeaveBehindForIcon(FolderIcon child) {
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) child.getLayoutParams();
        // While the folder is open, the position of the icon cannot change.
        lp.canReorder = false;
        if (mContainerType == HOTSEAT) {
            CellLayout cl = (CellLayout) getParent();
            cl.setFolderLeaveBehindCell(lp.getCellX(), lp.getCellY());
        }
    }

    @Override
    public void clearFolderLeaveBehind(FolderIcon child) {
        ((CellLayoutLayoutParams) child.getLayoutParams()).canReorder = true;
        if (mContainerType == HOTSEAT) {
            CellLayout cl = (CellLayout) getParent();
            cl.clearFolderLeaveBehind();
        }
    }

    void setTranslationProvider(@Nullable TranslationProvider provider) {
        mTranslationProvider = provider;
    }

    /** Returns the current {@link TranslationProvider translation provider}. */
    public @Nullable TranslationProvider getTranslationProvider() {
        return mTranslationProvider;
    }

    /** Provides translation values to apply when laying out child views. */
    public interface TranslationProvider {
        float getTranslationX(int cellX);
    }
}
