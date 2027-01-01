package com.android.launcher3;

import static com.android.launcher3.CellLayout.SPRING_LOADED_PROGRESS;
import static com.android.launcher3.LauncherAnimUtils.LAYOUT_HEIGHT;
import static com.android.launcher3.LauncherAnimUtils.LAYOUT_WIDTH;
import static com.android.launcher3.LauncherPrefs.RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN;
import static com.android.launcher3.Utilities.ATLEAST_Q;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_WIDGET_RESIZE_COMPLETED;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_WIDGET_RESIZE_STARTED;
import static com.android.launcher3.views.BaseDragLayer.LAYOUT_X;
import static com.android.launcher3.views.BaseDragLayer.LAYOUT_Y;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.LayoutTransition;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.Px;

import com.android.launcher3.LauncherConstants.ActivityCodes;
import com.android.launcher3.accessibility.DragViewStateAnnouncer;
import com.android.launcher3.celllayout.CellLayoutLayoutParams;
import com.android.launcher3.celllayout.CellPosMapper.CellPos;
import com.android.launcher3.config.FeatureFlags;
import com.android.launcher3.dragndrop.DragLayer;
import com.android.launcher3.keyboard.ViewGroupFocusHelper;
import com.android.launcher3.logging.InstanceId;
import com.android.launcher3.logging.InstanceIdSequence;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import com.android.launcher3.util.PendingRequestArgs;
import com.android.launcher3.views.ArrowTipView;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo;
import com.android.launcher3.widget.PendingAppWidgetHostView;
import com.android.launcher3.widget.util.WidgetSizes;

import java.util.ArrayList;
import java.util.List;

import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;
import app.lawnchair.preferences2.PreferenceManager2;
import app.lawnchair.theme.color.tokens.ColorTokens;
import app.lawnchair.theme.drawable.DrawableTokens;

public class AppWidgetResizeFrame extends AbstractFloatingView implements View.OnKeyListener {
    private static final int SNAP_DURATION_MS = 150;
    private static final float DIMMED_HANDLE_ALPHA = 0f;
    private static final float RESIZE_THRESHOLD = 0.66f;
    // LC-Note: Threshold for growing towards the screen edge once the finger has reached it.
    // Using 1 - RESIZE_THRESHOLD means the step can't be undone right after it is taken.
    private static final float EDGE_RESIZE_THRESHOLD = 1f - RESIZE_THRESHOLD;
    private static final int RESIZE_TRANSITION_DURATION_MS = 150;

    private static final String KEY_RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN = "launcher.reconfigurable_widget_education_tip_seen";
    private static final Rect sTmpRect = new Rect();
    private static final Rect sTmpRect2 = new Rect();

    private static final int[] sDragLayerLoc = new int[2];

    private static final int HANDLE_COUNT = 4;
    private static final int INDEX_LEFT = 0;
    private static final int INDEX_TOP = 1;
    private static final int INDEX_RIGHT = 2;
    private static final int INDEX_BOTTOM = 3;
    private static final float MIN_OPACITY_FOR_CELL_LAYOUT_DURING_INVALID_RESIZE = 0.5f;

    private final Launcher mLauncher;
    private final DragViewStateAnnouncer mStateAnnouncer;
    private final FirstFrameAnimatorHelper mFirstFrameAnimatorHelper;

    private final View[] mDragHandles = new View[HANDLE_COUNT];
    private final List<Rect> mSystemGestureExclusionRects = new ArrayList<>(HANDLE_COUNT);

    private LauncherAppWidgetHostView mWidgetView;
    private CellLayout mCellLayout;
    private DragLayer mDragLayer;
    private ImageButton mReconfigureButton;

    private final int mBackgroundPadding;
    private final int mTouchTargetWidth;

    private final int[] mDirectionVector = new int[2];
    private final int[] mLastDirectionVector = new int[2];

    private final IntRange mTempRange1 = new IntRange();
    private final IntRange mTempRange2 = new IntRange();

    private final IntRange mDeltaXRange = new IntRange();
    private final IntRange mBaselineX = new IntRange();

    private final IntRange mDeltaYRange = new IntRange();
    private final IntRange mBaselineY = new IntRange();

    private final InstanceId logInstanceId = new InstanceIdSequence().newInstanceId();

    private final ViewGroupFocusHelper mDragLayerRelativeCoordinateHelper;

    /**
     * In the two panel UI, it is not possible to resize a widget to cross its host
     * {@link CellLayout}'s sibling. When this happens, we gradually reduce the opacity of the
     * sibling {@link CellLayout} from 1f to
     * {@link #MIN_OPACITY_FOR_CELL_LAYOUT_DURING_INVALID_RESIZE}.
     */
    private final float mDragAcrossTwoPanelOpacityMargin;

    private boolean mLeftBorderActive;
    private boolean mRightBorderActive;
    private boolean mTopBorderActive;
    private boolean mBottomBorderActive;

    private boolean mHorizontalResizeActive;
    private boolean mVerticalResizeActive;

    // LC-Note: Whether the finger dragging the left/right handle is at that screen edge.
    private boolean mHorizontalEdgeReached;

    private int mRunningHInc;
    private int mRunningVInc;
    private int mMinHSpan;
    private int mMinVSpan;
    private int mMaxHSpan;
    private int mMaxVSpan;
    private int mDeltaX;
    private int mDeltaY;
    private int mDeltaXAddOn;
    private int mDeltaYAddOn;

    private int mTopTouchRegionAdjustment = 0;
    private int mBottomTouchRegionAdjustment = 0;

    private int[] mWidgetViewWindowPos;
    private final Rect mWidgetViewOldRect = new Rect();
    private final Rect mWidgetViewNewRect = new Rect();
    private final @Nullable LauncherAppWidgetHostView.CellChildViewPreLayoutListener
            mCellChildViewPreLayoutListener;
    private final @NonNull OnLayoutChangeListener mWidgetViewLayoutListener;

    private int mXDown, mYDown;

    public AppWidgetResizeFrame(Context context) {
        this(context, null);
    }

    public AppWidgetResizeFrame(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AppWidgetResizeFrame(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        mLauncher = Launcher.getLauncher(context);
        mStateAnnouncer = DragViewStateAnnouncer.createFor(this);

        mCellChildViewPreLayoutListener = FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()
                ? (v, left, top, right, bottom) -> {
                            if (mWidgetViewWindowPos == null) {
                                mWidgetViewWindowPos = new int[2];
                            }
                            v.getLocationInWindow(mWidgetViewWindowPos);
                            mWidgetViewOldRect.set(v.getLeft(), v.getTop(), v.getRight(),
                                    v.getBottom());
                            mWidgetViewNewRect.set(left, top, right, bottom);
                        }
                : null;

        mBackgroundPadding = getResources()
                .getDimensionPixelSize(R.dimen.resize_frame_background_padding);
        mTouchTargetWidth = 2 * mBackgroundPadding;
        mFirstFrameAnimatorHelper = new FirstFrameAnimatorHelper(this);

        for (int i = 0; i < HANDLE_COUNT; i++) {
            mSystemGestureExclusionRects.add(new Rect());
        }

        mDragAcrossTwoPanelOpacityMargin = mLauncher.getResources().getDimensionPixelSize(
                R.dimen.resize_frame_invalid_drag_across_two_panel_opacity_margin);
        mDragLayerRelativeCoordinateHelper = new ViewGroupFocusHelper(mLauncher.getDragLayer());

        mWidgetViewLayoutListener =
                (v, l, t, r, b, oldL, oldT, oldR, oldB) -> setCornerRadiusFromWidget();
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();

        mDragHandles[INDEX_LEFT] = findViewById(R.id.widget_resize_left_handle);
        mDragHandles[INDEX_TOP] = findViewById(R.id.widget_resize_top_handle);
        mDragHandles[INDEX_RIGHT] = findViewById(R.id.widget_resize_right_handle);
        mDragHandles[INDEX_BOTTOM] = findViewById(R.id.widget_resize_bottom_handle);

        int workspaceAccentColor = ColorTokens.WorkspaceAccentColor.resolveColor(getContext());
        for (int i = 0; i < HANDLE_COUNT; i++) {
            ((ImageView) mDragHandles[i]).setColorFilter(workspaceAccentColor);
        }
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        for (int i = 0; i < HANDLE_COUNT; i++) {
            View dragHandle = mDragHandles[i];
            mSystemGestureExclusionRects.get(i).set(dragHandle.getLeft(), dragHandle.getTop(),
                    dragHandle.getRight(), dragHandle.getBottom());
        }
        if (!ATLEAST_Q) return;
        setSystemGestureExclusionRects(mSystemGestureExclusionRects);
    }

    public static void showForWidget(LauncherAppWidgetHostView widget, CellLayout cellLayout) {
        PreferenceManager2 pref2 = PreferenceManager2.getInstance(widget.getContext());
        boolean force = PreferenceCacheExtensionsKt.firstCached(pref2.getForceWidgetResize());
        boolean unlimited = PreferenceCacheExtensionsKt.firstCached(pref2.getWidgetUnlimitedSize());

        // If widget is not added to view hierarchy, we cannot show resize frame at correct location
        if (widget.getParent() == null) {
            return;
        }
        Launcher launcher = Launcher.getLauncher(cellLayout.getContext());
        AbstractFloatingView.closeAllOpenViews(launcher);

        DragLayer dl = launcher.getDragLayer();
        AppWidgetResizeFrame frame = (AppWidgetResizeFrame) launcher.getLayoutInflater()
                .inflate(R.layout.app_widget_resize_frame, dl, false);
        frame.setupForWidget(widget, cellLayout, dl, force, unlimited);
        // Save widget item info as tag on resize frame; so that, the accessibility delegate can
        // attach actions that typically happen on widget (e.g. resize, move) also on the resize
        // frame.
        frame.setTag(widget.getTag());
        frame.setAccessibilityDelegate(launcher.getAccessibilityDelegate());
        frame.setContentDescription(launcher.asContext().getString(R.string.widget_frame_name,
                widget.getContentDescription()));
        ((DragLayer.LayoutParams) frame.getLayoutParams()).customPosition = true;

        dl.addView(frame);
        frame.mIsOpen = true;
        frame.post(() -> frame.snapToWidget(false));
    }

    private void setCornerRadiusFromWidget() {
        if (mWidgetView != null && mWidgetView.hasEnforcedCornerRadius()) {
            float enforcedCornerRadius = mWidgetView.getEnforcedCornerRadius();
            ImageView imageView = findViewById(R.id.widget_resize_frame);
            Drawable d = imageView.getDrawable();
            if (d instanceof GradientDrawable) {
                GradientDrawable gd = (GradientDrawable) d.mutate();
                gd.setCornerRadius(enforcedCornerRadius);
            }
        }
    }

    /**
     *  Retrieves the view where accessibility actions happen.
     */
    public View getViewForAccessibility() {
        return mWidgetView;
    }

    private void setupForWidget(LauncherAppWidgetHostView widgetView, CellLayout cellLayout,
            DragLayer dragLayer, boolean force, boolean unlimited) {
        mCellLayout = cellLayout;
        mCellLayout.setFoldShowFineDots(true); // Fold: DIY fine grid dots while resizing
        mWidgetView = widgetView;
        LauncherAppWidgetProviderInfo info = (LauncherAppWidgetProviderInfo)
                widgetView.getAppWidgetInfo();
        mDragLayer = dragLayer;
        InvariantDeviceProfile idp = LauncherAppState.getIDP(cellLayout.getContext());
        // Origami: separate layouts (M2), the wide inner page's own grid bounds the resize
        // (inv's grid everywhere else, exactly as before)
        final DeviceProfile foldHomeDp = mLauncher.getDeviceProfile();
        final int gridCols = foldHomeDp.isWideHome() ? foldHomeDp.getHomeColumns() : idp.numColumns;
        final int gridRows = foldHomeDp.isWideHome() ? foldHomeDp.getHomeRows() : idp.numRows;

        int resizeMode;
        if (force) {
            resizeMode = AppWidgetProviderInfo.RESIZE_BOTH;
        } else {
            resizeMode = info.resizeMode;
        }


        if (unlimited) {
            mMinHSpan = 1;
            mMinVSpan = 1;
            mMaxHSpan = gridCols;
            mMaxVSpan = gridRows;
            // If widget is resizable in any direction, make it resizable in both
            if (resizeMode != AppWidgetProviderInfo.RESIZE_NONE) {
                resizeMode = AppWidgetProviderInfo.RESIZE_BOTH;
            }
        } else {
            mMinHSpan = info.minSpanX;
            mMinVSpan = info.minSpanY;
            mMaxHSpan = info.maxSpanX;
            mMaxVSpan = info.maxSpanY;
        }

        // Fold: DIY free canvas - resize freely in sub-cell steps, beyond the provider's limits
        // (its contents are scaled to stay within them, see foldApplyScale)
        mFoldFree = cellLayout.isFoldFreeCanvas();
        if (mFoldFree) {
            mFoldRawMinX = Math.max(1, mMinHSpan);
            mFoldRawMinY = Math.max(1, mMinVSpan);
            mFoldRawMaxX = mMaxHSpan;
            mFoldRawMaxY = mMaxVSpan;
            int quarter = Math.max(1, idp.foldGridMultiplier / 4);
            // Fold (Dec 2026): the frame stops at the widget's own minimum size unless Scale
            // contents is already on for it (then it may go down to a quarter cell, the
            // contents drawn smaller to fit); dragging a stack's edge used to squash it to a
            // thin strip with its widgets reflowed into one tiny line.
            app.lawnchair.diy.FoldItemStyles.Style foldSt = widgetView.getTag() instanceof ItemInfo fi
                    ? app.lawnchair.diy.FoldItemStyles.get(fi.id) : null;
            mFoldScaleOn = foldSt != null
                    && (foldSt.getWidgetScale() != 1f || foldSt.getWidgetAspect() > 0f);
            if (mFoldScaleOn) {
                mMinHSpan = quarter;
                mMinVSpan = quarter;
            } else {
                mMinHSpan = Math.max(quarter, Math.min(mFoldRawMinX, gridCols));
                mMinVSpan = Math.max(quarter, Math.min(mFoldRawMinY, gridRows));
            }
            mMaxHSpan = gridCols;
            mMaxVSpan = gridRows;
            resizeMode = AppWidgetProviderInfo.RESIZE_BOTH;
            if (widgetView.getTag() instanceof ItemInfo foldInfo) {
                mFoldUndo = app.lawnchair.diy.FoldDiyUndo.capture(foldInfo, widgetView);
            }
        }

        // Fold: a widget stack's view is a host view whose tag is the stack, not a widget
        ItemInfo widgetInfoOnView = (ItemInfo) mWidgetView.getTag();
        // Only show resize handles for the directions in which resizing is possible.

        // on font / display change, the dp/px size of a cell changes, which means, existing spans
        // may be invalid. User should be able to resize to the correct widget size.
        boolean isWidgetVSpanInvalid = widgetInfoOnView.spanY < mMinVSpan;
        // Lawnchair: use the (possibly overridden) resizeMode so force/unlimited resize can
        // show handles even for widgets whose provider declares limited/no resizing.
        mVerticalResizeActive = (resizeMode & AppWidgetProviderInfo.RESIZE_VERTICAL) != 0 && (
                (mMinVSpan < gridRows && mMaxVSpan > 1 && mMinVSpan < mMaxVSpan)
                        || isWidgetVSpanInvalid);
        if (!mVerticalResizeActive) {
            mDragHandles[INDEX_TOP].setVisibility(GONE);
            mDragHandles[INDEX_BOTTOM].setVisibility(GONE);
        }

        // on font / display change, the dp/px size of a cell changes, which means, existing spans
        // may be invalid. User should be able to resize to the correct widget size.
        boolean isWidgetHSpanInvalid = widgetInfoOnView.spanX < mMinHSpan;
        // Lawnchair: use the (possibly overridden) resizeMode so force/unlimited resize can
        // show handles even for widgets whose provider declares limited/no resizing.
        mHorizontalResizeActive =
                (resizeMode & AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0 && (
                        (mMinHSpan < gridCols && mMaxHSpan > 1 && mMinHSpan < mMaxHSpan)
                                || isWidgetHSpanInvalid);
        if (!mHorizontalResizeActive) {
            mDragHandles[INDEX_LEFT].setVisibility(GONE);
            mDragHandles[INDEX_RIGHT].setVisibility(GONE);
        }

        mReconfigureButton = (ImageButton) findViewById(R.id.widget_reconfigure_button);
        if (info.isReconfigurable()) {
            mReconfigureButton.setVisibility(VISIBLE);
            mReconfigureButton.setOnClickListener(view -> {
                mLauncher.setWaitingForResult(
                        PendingRequestArgs.forWidgetInfo(
                                mWidgetView.getAppWidgetId(),
                                // Widget add handler is null since we're reconfiguring an existing
                                // widget.
                                /* widgetHandler= */ null,
                                (ItemInfo) mWidgetView.getTag()));
                mLauncher
                        .getAppWidgetHolder()
                        .startConfigActivity(
                                mLauncher,
                                mWidgetView.getAppWidgetId(),
                                ActivityCodes.REQUEST_RECONFIGURE_APPWIDGET);
            });
            if (!hasSeenReconfigurableWidgetEducationTip()) {
                post(() -> {
                    if (showReconfigurableWidgetEducationTip() != null) {
                        LauncherPrefs.get(getContext()).put(
                                RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN, true);
                    }
                });
            }
        }

        if (FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()) {
            mWidgetView.setCellChildViewPreLayoutListener(mCellChildViewPreLayoutListener);
            mWidgetViewOldRect.set(mWidgetView.getLeft(), mWidgetView.getTop(),
                    mWidgetView.getRight(),
                    mWidgetView.getBottom());
            mWidgetViewNewRect.set(mWidgetViewOldRect);
        }

        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) mWidgetView.getLayoutParams();
        ItemInfo widgetInfo = (ItemInfo) mWidgetView.getTag();
        CellPos presenterPos = mLauncher.getCellPosMapper().mapModelToPresenter(widgetInfo);
        lp.setCellX(presenterPos.cellX);
        lp.setTmpCellX(presenterPos.cellX);
        lp.setCellY(presenterPos.cellY);
        lp.setTmpCellY(presenterPos.cellY);
        lp.cellHSpan = widgetInfo.spanX;
        lp.cellVSpan = widgetInfo.spanY;
        lp.isLockedToGrid = true;

        // When we create the resize frame, we first mark all cells as unoccupied. The appropriate
        // cells (same if not resized, or different) will be marked as occupied when the resize
        // frame is dismissed.
        mCellLayout.markCellsAsUnoccupiedForView(mWidgetView);

        mLauncher.getStatsLogManager()
                .logger()
                .withInstanceId(logInstanceId)
                .withItemInfo(widgetInfo)
                .log(LAUNCHER_WIDGET_RESIZE_STARTED);

        setOnKeyListener(this);

        setCornerRadiusFromWidget();
        mWidgetView.addOnLayoutChangeListener(mWidgetViewLayoutListener);
        mWidgetView.addOnAttachStateChangeListener(mFoldWidgetAttach);
    }

    // Fold (1 Jan 2027, Alex: after resizing the Health widget the frame was left drawn on home):
    // the frame never outlives its widget view (a rebind or a new view for the widget), home
    // leaving the screen, or a resize by more than FOLD_IDLE_CLOSE_MS; and any touch down outside
    // its handles closes it, even one the widget or a DIY gesture keeps from the drag layer.
    private static final long FOLD_IDLE_CLOSE_MS = 2500;
    private final View.OnAttachStateChangeListener mFoldWidgetAttach =
            new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) { }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    foldClose("its widget view left home");
                }
            };
    private final Runnable mFoldIdleClose = () -> foldClose("resize finished");

    // Fold (1 Jan 19:38): one close at a time; removing the frame hides its window, which must
    // not start a second close (ResizeFrameClose).
    private final app.lawnchair.foldmotion.ResizeFrameClose mFoldCloseGate =
            new app.lawnchair.foldmotion.ResizeFrameClose();

    private void foldClose(String why) {
        removeCallbacks(mFoldIdleClose);
        if (!mFoldCloseGate.shouldAutoClose(mIsOpen)) return;
        android.util.Log.i("FoldWidget", "resize frame: closed (" + why + ") for widget "
                + (mWidgetView != null ? mWidgetView.getAppWidgetId() : -1));
        close(false);
    }

    /** Fold: whether a touch (drag layer coordinates) is on a resize handle or the reconfigure button. */
    private boolean foldIsOnControls(MotionEvent ev) {
        int x = (int) ev.getX() - getLeft();
        int y = (int) ev.getY() - getTop();
        return app.lawnchair.foldmotion.WidgetContent.onResizeHandle(x, y, getWidth(), getHeight(),
                mTouchTargetWidth, mTopTouchRegionAdjustment, mBottomTouchRegionAdjustment,
                mHorizontalResizeActive, mVerticalResizeActive)
                || isTouchOnReconfigureButton(ev);
    }

    /**
     * Fold: called by the drag layer for every ACTION_DOWN before anything can take the touch;
     * closes an open resize frame when the touch is not on its handles.
     */
    public static void foldOnDragLayerDown(
            @Nullable com.android.launcher3.views.ActivityContext container, MotionEvent ev) {
        if (container == null || ev.getActionMasked() != MotionEvent.ACTION_DOWN) return;
        AppWidgetResizeFrame frame = AbstractFloatingView.getOpenView(container,
                AbstractFloatingView.TYPE_WIDGET_RESIZE_FRAME);
        if (frame == null) return;
        frame.removeCallbacks(frame.mFoldIdleClose);
        if (!frame.foldIsOnControls(ev)) frame.foldClose("touch outside its handles");
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (mFoldCloseGate.closeOnWindowHidden(visibility == View.VISIBLE, mIsOpen,
                isAttachedToWindow() && getParent() != null)) {
            foldClose("home hidden");
        }
    }

    public boolean beginResizeIfPointInRegion(int x, int y) {
        mLeftBorderActive = (x < mTouchTargetWidth) && mHorizontalResizeActive;
        mRightBorderActive = (x > getWidth() - mTouchTargetWidth) && mHorizontalResizeActive;
        mTopBorderActive = (y < mTouchTargetWidth + mTopTouchRegionAdjustment)
                && mVerticalResizeActive;
        mBottomBorderActive = (y > getHeight() - mTouchTargetWidth + mBottomTouchRegionAdjustment)
                && mVerticalResizeActive;

        boolean anyBordersActive = mLeftBorderActive || mRightBorderActive
                || mTopBorderActive || mBottomBorderActive;

        if (anyBordersActive) {
            mDragHandles[INDEX_LEFT].setAlpha(mLeftBorderActive ? 1.0f : DIMMED_HANDLE_ALPHA);
            mDragHandles[INDEX_RIGHT].setAlpha(mRightBorderActive ? 1.0f :DIMMED_HANDLE_ALPHA);
            mDragHandles[INDEX_TOP].setAlpha(mTopBorderActive ? 1.0f : DIMMED_HANDLE_ALPHA);
            mDragHandles[INDEX_BOTTOM].setAlpha(mBottomBorderActive ? 1.0f : DIMMED_HANDLE_ALPHA);
        }

        // LC-Note: Bound the widget's edge (the frame overhangs it by mBackgroundPadding) so the
        // last column stays reachable; include 0 so an overhanging frame isn't pulled inward.
        if (mLeftBorderActive) {
            mDeltaXRange.setIncludingZero(-getLeft() - mBackgroundPadding,
                    getWidth() - 2 * mTouchTargetWidth);
        } else if (mRightBorderActive) {
            mDeltaXRange.setIncludingZero(2 * mTouchTargetWidth - getWidth(),
                    mDragLayer.getWidth() - getRight() + mBackgroundPadding);
        } else {
            mDeltaXRange.set(0, 0);
        }
        mBaselineX.set(getLeft(), getRight());

        if (mTopBorderActive) {
            // Fold: the top edge stops below the rows kept for the Glance
            int minDeltaY = -getTop();
            int reservedRows = mCellLayout.getFoldReservedRows();
            if (reservedRows > 0
                    && mWidgetView.getLayoutParams() instanceof CellLayoutLayoutParams wlp) {
                int cellY = wlp.useTmpCoords ? wlp.getTmpCellY() : wlp.getCellY();
                float yThreshold = mCellLayout.getFoldPitchY(); // Fold: exact pitch
                minDeltaY = Math.max(minDeltaY,
                        -Math.round(Math.max(0, cellY - reservedRows) * yThreshold));
            }
            mDeltaYRange.set(Math.min(0, minDeltaY), getHeight() - 2 * mTouchTargetWidth);
        } else if (mBottomBorderActive) {
            mDeltaYRange.set(2 * mTouchTargetWidth - getHeight(), mDragLayer.getHeight() - getBottom());
        } else {
            mDeltaYRange.set(0, 0);
        }
        mBaselineY.set(getTop(), getBottom());

        if (mFoldFree && anyBordersActive) foldBeginResize(); // Fold: DIY free canvas
        return anyBordersActive;
    }

    /**
     *  Based on the deltas, we resize the frame.
     */
    public void visualizeResizeForDelta(int deltaX, int deltaY) {
        mDeltaX = mDeltaXRange.clamp(deltaX);
        mDeltaY = mDeltaYRange.clamp(deltaY);

        DragLayer.LayoutParams lp = (DragLayer.LayoutParams) getLayoutParams();
        mDeltaX = mDeltaXRange.clamp(deltaX);
        mBaselineX.applyDelta(mLeftBorderActive, mRightBorderActive, mDeltaX, mTempRange1);
        lp.x = mTempRange1.start;
        lp.width = mTempRange1.size();

        mDeltaY = mDeltaYRange.clamp(deltaY);
        mBaselineY.applyDelta(mTopBorderActive, mBottomBorderActive, mDeltaY, mTempRange1);
        lp.y = mTempRange1.start;
        lp.height = mTempRange1.size();

        // LC-Note: The finger can't travel past the screen edge, see getHSpanIncrement.
        int fingerX = mXDown + deltaX;
        mHorizontalEdgeReached = (mLeftBorderActive && fingerX <= mBackgroundPadding)
                || (mRightBorderActive && fingerX >= mDragLayer.getWidth() - mBackgroundPadding);

        resizeWidgetIfNeeded(false);

        // Handle invalid resize across CellLayouts in the two panel UI.
        if (mCellLayout.getParent() instanceof Workspace) {
            Workspace<?> workspace = (Workspace<?>) mCellLayout.getParent();
            CellLayout pairedCellLayout = workspace.getScreenPair(mCellLayout);
            if (pairedCellLayout != null) {
                Rect focusedCellLayoutBound = sTmpRect;
                mDragLayerRelativeCoordinateHelper.viewToRect(mCellLayout, focusedCellLayoutBound);
                Rect resizeFrameBound = sTmpRect2;
                findViewById(R.id.widget_resize_frame).getGlobalVisibleRect(resizeFrameBound);
                float progress = 1f;
                if (workspace.indexOfChild(pairedCellLayout) < workspace.indexOfChild(mCellLayout)
                        && mDeltaX < 0
                        && resizeFrameBound.left < focusedCellLayoutBound.left) {
                    // Resize from right to left.
                    progress = (mDragAcrossTwoPanelOpacityMargin + mDeltaX)
                            / mDragAcrossTwoPanelOpacityMargin;
                } else if (workspace.indexOfChild(pairedCellLayout)
                                > workspace.indexOfChild(mCellLayout)
                        && mDeltaX > 0
                        && resizeFrameBound.right > focusedCellLayoutBound.right) {
                    // Resize from left to right.
                    progress = (mDragAcrossTwoPanelOpacityMargin - mDeltaX)
                            / mDragAcrossTwoPanelOpacityMargin;
                }
                float alpha = Math.max(MIN_OPACITY_FOR_CELL_LAYOUT_DURING_INVALID_RESIZE, progress);
                float springLoadedProgress = Math.min(1f, 1f - progress);
                updateInvalidResizeEffect(mCellLayout, pairedCellLayout, alpha,
                        springLoadedProgress);
            }
        }

        requestLayout();
    }

    private static int getSpanIncrement(float deltaFrac) {
        return Math.abs(deltaFrac) > RESIZE_THRESHOLD ? Math.round(deltaFrac) : 0;
    }

    /**
     * LC-Note: Like {@link #getSpanIncrement(float)}, but once the finger hits the screen edge a
     * partial step towards it counts, so the last column stays reachable.
     */
    private int getHSpanIncrement(float deltaFrac) {
        if (mHorizontalEdgeReached) {
            if (mRightBorderActive && deltaFrac > EDGE_RESIZE_THRESHOLD) {
                return Math.max(1, Math.round(deltaFrac));
            }
            if (mLeftBorderActive && deltaFrac < -EDGE_RESIZE_THRESHOLD) {
                return Math.min(-1, Math.round(deltaFrac));
            }
        }
        return getSpanIncrement(deltaFrac);
    }

    /**
     *  Based on the current deltas, we determine if and how to resize the widget.
     */
    private void resizeWidgetIfNeeded(boolean onDismiss) {
        ViewGroup.LayoutParams wlp = mWidgetView.getLayoutParams();
        if (!(wlp instanceof CellLayoutLayoutParams)) {
            return;
        }
        if (mFoldFree) {
            foldFreeResize(onDismiss); // Fold: DIY free canvas
            return;
        }
        DeviceProfile dp = mLauncher.getDeviceProfile();
        // Fold: DIY fine grid, the exact sub-cell pitch (the int sub-cell can be <= 0 at 24x)
        float xThreshold = mCellLayout.getFoldPitchX();
        float yThreshold = mCellLayout.getFoldPitchY();

        // LC-Note: Horizontal steps use the edge-aware increment, see getHSpanIncrement.
        int hSpanInc = getHSpanIncrement((mDeltaX + mDeltaXAddOn) / xThreshold - mRunningHInc);
        int vSpanInc = getSpanIncrement((mDeltaY + mDeltaYAddOn) / yThreshold - mRunningVInc);

        if (!onDismiss && (hSpanInc == 0 && vSpanInc == 0)) return;

        mDirectionVector[0] = 0;
        mDirectionVector[1] = 0;

        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) wlp;

        int spanX = lp.cellHSpan;
        int spanY = lp.cellVSpan;
        int cellX = lp.useTmpCoords ? lp.getTmpCellX() : lp.getCellX();
        int cellY = lp.useTmpCoords ? lp.getTmpCellY() : lp.getCellY();

        // For each border, we bound the resizing based on the minimum width, and the maximum
        // expandability.
        mTempRange1.set(cellX, spanX + cellX);
        int hSpanDelta = mTempRange1.applyDeltaAndBound(mLeftBorderActive, mRightBorderActive,
                hSpanInc, mMinHSpan, mMaxHSpan, mCellLayout.getCountX(), mTempRange2);
        cellX = mTempRange2.start;
        spanX = mTempRange2.size();
        if (hSpanDelta != 0) {
            mDirectionVector[0] = mLeftBorderActive ? -1 : 1;
        }

        mTempRange1.set(cellY, spanY + cellY);
        int vSpanDelta = mTempRange1.applyDeltaAndBound(mTopBorderActive, mBottomBorderActive,
                vSpanInc, mMinVSpan, mMaxVSpan, mCellLayout.getCountY(), mTempRange2);
        cellY = mTempRange2.start;
        spanY = mTempRange2.size();
        // Fold: keep the widget out of the rows kept for the Glance (a widget already in them is
        // pushed down, or shrunk from the top)
        int reservedRows = mCellLayout.getFoldReservedRows();
        if (cellY < reservedRows) {
            int bottom = cellY + spanY;
            cellY = reservedRows;
            spanY = bottom - reservedRows;
            if (spanY < Math.max(1, mMinVSpan)) {
                spanY = Math.min(Math.max(1, Math.max(mMinVSpan, lp.cellVSpan)),
                        mCellLayout.getCountY() - reservedRows);
            }
            if (spanY < 1) return;
            vSpanDelta = spanY - lp.cellVSpan;
        }
        if (vSpanDelta != 0) {
            mDirectionVector[1] = mTopBorderActive ? -1 : 1;
        }

        if (!onDismiss && vSpanDelta == 0 && hSpanDelta == 0) return;

        // We always want the final commit to match the feedback, so we make sure to use the
        // last used direction vector when committing the resize / reorder.
        if (onDismiss) {
            mDirectionVector[0] = mLastDirectionVector[0];
            mDirectionVector[1] = mLastDirectionVector[1];
        } else {
            mLastDirectionVector[0] = mDirectionVector[0];
            mLastDirectionVector[1] = mDirectionVector[1];
        }

        // We don't want to evaluate resize if a widget was pending config activity and was already
        // occupying a space on the screen. This otherwise will cause reorder algorithm evaluate a
        // different location for the widget and cause a jump.
        if (!(mWidgetView instanceof PendingAppWidgetHostView) && mCellLayout.createAreaForResize(
                cellX, cellY, spanX, spanY, mWidgetView, mDirectionVector, onDismiss)) {
            // Fold: DIY fine grid - announce whole cells, and only when they change.
            InvariantDeviceProfile foldIdp = mLauncher.getDeviceProfile().inv;
            int shownX = app.lawnchair.diy.FineGrid.displaySpan(spanX, foldIdp);
            int shownY = app.lawnchair.diy.FineGrid.displaySpan(spanY, foldIdp);
            if (mStateAnnouncer != null
                    && (app.lawnchair.diy.FineGrid.displaySpan(lp.cellHSpan, foldIdp) != shownX
                    || app.lawnchair.diy.FineGrid.displaySpan(lp.cellVSpan, foldIdp) != shownY)) {
                mStateAnnouncer.announce(
                        mLauncher.getString(R.string.widget_resized, shownX, shownY));
            }

            if (lp.cellHSpan != spanX || lp.cellVSpan != spanY) {
                mCellLayout.performFoldFineTick(); // Fold: DIY fine grid, a tick per sub-cell
            }
            lp.setTmpCellX(cellX);
            lp.setTmpCellY(cellY);
            lp.cellHSpan = spanX;
            lp.cellVSpan = spanY;
            mRunningVInc += vSpanDelta;
            mRunningHInc += hSpanDelta;

            if (!onDismiss) {
                WidgetSizes.updateWidgetSizeRanges(mWidgetView, mLauncher, spanX, spanY);
            }
        }
        mWidgetView.requestLayout();
    }

    // Fold: DIY free canvas resize. The widget follows the finger in sub-cell steps (3-4 dp at
    // Free), snapping its moving edges to alignment guides; any size from a quarter cell to the
    // whole page is allowed, with Scale contents keeping the widget's own layout within its
    // provider's limits.
    private boolean mFoldFree;
    private int mFoldRawMinX, mFoldRawMinY, mFoldRawMaxX, mFoldRawMaxY;
    private final android.graphics.RectF mFoldStartRect = new android.graphics.RectF();
    private final int[] mFoldStartCell = new int[4];
    private float mFoldPageScale = 1f;
    private final app.lawnchair.diy.FoldSnap.Guides mFoldGuides =
            new app.lawnchair.diy.FoldSnap.Guides();
    private long mFoldSnapSignature = 0L;
    private app.lawnchair.diy.FoldDiyUndo.Snapshot mFoldUndo;
    private boolean mFoldChanged = false;
    // Fold: DIY scale to fit - whether Scale contents was on when the resize began, and the
    // widget's layout box then (px, unscaled): outside its own size limits (or with Scale
    // contents on) it keeps that box, drawn uniformly scaled and centred in its new cells.
    private boolean mFoldScaleOn = false;
    private float mFoldBoxW = 0f, mFoldBoxH = 0f;
    private final int[] mFoldBoxSpans = new int[2];

    private void foldBeginResize() {
        if (!(mWidgetView.getLayoutParams() instanceof CellLayoutLayoutParams lp)) return;
        mFoldStartCell[0] = lp.useTmpCoords ? lp.getTmpCellX() : lp.getCellX();
        mFoldStartCell[1] = lp.useTmpCoords ? lp.getTmpCellY() : lp.getCellY();
        mFoldStartCell[2] = lp.cellHSpan;
        mFoldStartCell[3] = lp.cellVSpan;
        Rect r = new Rect();
        mCellLayout.cellToRect(mFoldStartCell[0], mFoldStartCell[1], mFoldStartCell[2],
                mFoldStartCell[3], r);
        mFoldStartRect.set(r);
        mFoldPageScale = app.lawnchair.diy.FoldFreeCanvas.scaleOf(mLauncher, mCellLayout);
        mFoldSnapSignature = 0L;
        // Fold: the layout box the widget has now (its cells / scale, or its fit box)
        float cw = mFoldStartRect.width();
        float ch = mFoldStartRect.height();
        app.lawnchair.diy.FoldItemStyles.Style st = mWidgetView.getTag() instanceof ItemInfo bi
                ? app.lawnchair.diy.FoldItemStyles.get(bi.id) : null;
        float s0 = st != null && st.getWidgetScale() > 0f ? st.getWidgetScale() : 1f;
        float a0 = st != null ? st.getWidgetAspect() : 0f;
        if (a0 > 0f) {
            mFoldBoxW = Math.min(cw / s0, a0 * ch / s0);
            mFoldBoxH = mFoldBoxW / a0;
        } else {
            mFoldBoxW = cw / s0;
            mFoldBoxH = ch / s0;
        }
        // Resizes don't add up across touches here: each starts from where the widget is.
        mDeltaXAddOn = 0;
        mDeltaYAddOn = 0;
        mRunningHInc = 0;
        mRunningVInc = 0;
    }

    private void foldFreeResize(boolean onDismiss) {
        if (!(mWidgetView.getLayoutParams() instanceof CellLayoutLayoutParams lp)) return;
        int cellX = lp.useTmpCoords ? lp.getTmpCellX() : lp.getCellX();
        int cellY = lp.useTmpCoords ? lp.getTmpCellY() : lp.getCellY();
        int spanX = lp.cellHSpan;
        int spanY = lp.cellVSpan;
        if (!onDismiss && (mLeftBorderActive || mRightBorderActive || mTopBorderActive
                || mBottomBorderActive)) {
            android.graphics.RectF r = new android.graphics.RectF(mFoldStartRect);
            float dx = mDeltaX / mFoldPageScale;
            float dy = mDeltaY / mFoldPageScale;
            int edges = 0;
            if (mLeftBorderActive) {
                r.left += dx;
                edges |= app.lawnchair.diy.FoldSnap.LEFT;
            } else if (mRightBorderActive) {
                r.right += dx;
                edges |= app.lawnchair.diy.FoldSnap.RIGHT;
            }
            if (mTopBorderActive) {
                r.top += dy;
                edges |= app.lawnchair.diy.FoldSnap.TOP;
            } else if (mBottomBorderActive) {
                r.bottom += dy;
                edges |= app.lawnchair.diy.FoldSnap.BOTTOM;
            }
            if (app.lawnchair.diy.FoldFreeCanvas.snapEnabled(mLauncher)) {
                app.lawnchair.diy.FoldSnap.snapResize(r, edges,
                        app.lawnchair.diy.FoldFreeCanvas.itemRects(mCellLayout, mWidgetView),
                        app.lawnchair.diy.FoldFreeCanvas.frame(mLauncher, mCellLayout),
                        app.lawnchair.diy.FoldFreeCanvas.threshold(mLauncher, mCellLayout),
                        mFoldGuides);
            } else {
                mFoldGuides.clear();
            }
            mCellLayout.setFoldGuides(mFoldGuides);
            mFoldSnapSignature = app.lawnchair.diy.FoldFreeCanvas.tickOnNewSnap(mCellLayout,
                    mFoldGuides, mFoldSnapSignature);

            float px = mCellLayout.getFoldPitchX();
            float py = mCellLayout.getFoldPitchY();
            int bx = mLauncher.getDeviceProfile().cellLayoutBorderSpacePx.x;
            int by = mLauncher.getDeviceProfile().cellLayoutBorderSpacePx.y;
            float padL = mCellLayout.getPaddingLeft();
            float padT = mCellLayout.getPaddingTop();
            int countX = mCellLayout.getCountX();
            int countY = mCellLayout.getCountY();
            int reserved = Math.min(mCellLayout.getFoldReservedRows(), countY - 1);
            int sx = mFoldStartCell[0];
            int sy = mFoldStartCell[1];
            int ex = mFoldStartCell[0] + mFoldStartCell[2];
            int ey = mFoldStartCell[1] + mFoldStartCell[3];
            if (mLeftBorderActive) {
                sx = Math.round((r.left - padL) / px);
                sx = Math.max(0, Math.min(sx, ex - mMinHSpan));
            } else if (mRightBorderActive) {
                ex = Math.round((r.right + bx - padL) / px);
                ex = Math.min(countX, Math.max(ex, sx + mMinHSpan));
            }
            if (mTopBorderActive) {
                sy = Math.round((r.top - padT) / py);
                sy = Math.max(reserved, Math.min(sy, ey - mMinVSpan));
            } else if (mBottomBorderActive) {
                ey = Math.round((r.bottom + by - padT) / py);
                ey = Math.min(countY, Math.max(ey, sy + mMinVSpan));
            }
            cellX = sx;
            cellY = sy;
            spanX = Math.max(1, ex - sx);
            spanY = Math.max(1, ey - sy);
            if (cellX == (lp.useTmpCoords ? lp.getTmpCellX() : lp.getCellX())
                    && cellY == (lp.useTmpCoords ? lp.getTmpCellY() : lp.getCellY())
                    && spanX == lp.cellHSpan && spanY == lp.cellVSpan) {
                return;
            }
            mFoldChanged = true;
        }

        if (mWidgetView instanceof PendingAppWidgetHostView) return;
        mCellLayout.createAreaForResize(cellX, cellY, spanX, spanY, mWidgetView,
                mDirectionVector, onDismiss);
        lp.setTmpCellX(cellX);
        lp.setTmpCellY(cellY);
        lp.cellHSpan = spanX;
        lp.cellVSpan = spanY;
        foldApplyScale(spanX, spanY, onDismiss);
        if (!onDismiss) {
            // Fold: the provider is told the size it is laid out at (its box when scaled to fit)
            WidgetSizes.updateWidgetSizeRanges(mWidgetView, mLauncher,
                    mFoldBoxSpans[0], mFoldBoxSpans[1]);
        } else {
            mCellLayout.foldResetTempCoords(); // Fold: nothing is left on a temp cell
            mCellLayout.setFoldGuides(null);
            if (mFoldChanged) app.lawnchair.diy.FoldDiyUndo.push(mFoldUndo);
            mFoldChanged = false;
        }
        mWidgetView.requestLayout();
    }

    /**
     * Fold: Scale contents for a freely resized widget (DIY scale to fit). Inside the provider's
     * own size limits, with Scale contents off, the widget is simply laid out at its new cells
     * (scale 1). Otherwise (made smaller than its minimum with Scale contents on, or bigger than
     * its maximum) it keeps the layout box it had when the resize began, drawn at one uniform
     * scale that fits the new cells and centred - so it never reflows into a tiny strip. The
     * scale and the box's aspect ratio are saved in the item's style ([save]) or kept live.
     * Fills {@link #mFoldBoxSpans} with the spans the widget is laid out at. Returns the scale.
     */
    private float foldApplyScale(int spanX, int spanY, boolean save) {
        mFoldBoxSpans[0] = Math.max(1, spanX);
        mFoldBoxSpans[1] = Math.max(1, spanY);
        if (!(mWidgetView.getTag() instanceof ItemInfo info)) return 1f;
        app.lawnchair.diy.FoldItemStyles.Style st = app.lawnchair.diy.FoldItemStyles.get(info.id);
        if (st == null) st = new app.lawnchair.diy.FoldItemStyles.Style();
        // Opened and closed without a resize: its scale stays as it was
        if (!mFoldChanged || mFoldBoxW <= 0f || mFoldBoxH <= 0f) return st.getWidgetScale();
        int countX = mCellLayout.getCountX();
        int countY = mCellLayout.getCountY();
        int maxX = mFoldRawMaxX > 0 ? Math.min(mFoldRawMaxX, countX) : countX;
        int maxY = mFoldRawMaxY > 0 ? Math.min(mFoldRawMaxY, countY) : countY;
        boolean inLimits = spanX >= mFoldRawMinX && spanY >= mFoldRawMinY
                && spanX <= maxX && spanY <= maxY;
        float s;
        float aspect;
        if ((!mFoldScaleOn && inLimits) || mFoldBoxW <= 0f || mFoldBoxH <= 0f) {
            s = 1f;
            aspect = 0f;
        } else {
            float px = mCellLayout.getFoldPitchX();
            float py = mCellLayout.getFoldPitchY();
            int bx = mLauncher.getDeviceProfile().cellLayoutBorderSpacePx.x;
            int by = mLauncher.getDeviceProfile().cellLayoutBorderSpacePx.y;
            float w = Math.max(1f, spanX * px - bx);
            float h = Math.max(1f, spanY * py - by);
            s = Math.min(w / mFoldBoxW, h / mFoldBoxH);
            s = Math.max(app.lawnchair.diy.FoldItemStyles.MIN_WIDGET_SCALE,
                    Math.min(app.lawnchair.diy.FoldItemStyles.MAX_WIDGET_SCALE, s));
            s = Math.round(s * 100f) / 100f;
            aspect = mFoldBoxW / mFoldBoxH;
            if (Math.abs(s - 1f) < 0.005f && inLimits && !mFoldScaleOn) {
                s = 1f;
                aspect = 0f;
            } else {
                mFoldBoxSpans[0] = Math.max(1, Math.round((mFoldBoxW + bx) / px));
                mFoldBoxSpans[1] = Math.max(1, Math.round((mFoldBoxH + by) / py));
            }
        }
        // Fold: rotation, lock and group are kept
        app.lawnchair.diy.FoldItemStyles.Style ns = st.withWidgetScale(s, aspect);
        if (save) {
            app.lawnchair.diy.FoldItemStyles.set(mLauncher, info.id, ns);
        } else {
            app.lawnchair.diy.FoldItemStyles.setLive(info.id, ns);
        }
        return s;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();

        // We are done with resizing the widget. Save the widget size & position to LauncherModel
        resizeWidgetIfNeeded(true);
        mLauncher.getStatsLogManager()
                .logger()
                .withInstanceId(logInstanceId)
                .withItemInfo((ItemInfo) mWidgetView.getTag())
                .log(LAUNCHER_WIDGET_RESIZE_COMPLETED);
    }

    private void onTouchUp() {
        DeviceProfile dp = mLauncher.getDeviceProfile();
        // Fold: DIY fine grid, the exact sub-cell pitch
        float xThreshold = mCellLayout.getFoldPitchX();
        float yThreshold = mCellLayout.getFoldPitchY();

        mDeltaXAddOn = Math.round(mRunningHInc * xThreshold);
        mDeltaYAddOn = Math.round(mRunningVInc * yThreshold);
        mDeltaX = 0;
        mDeltaY = 0;
        mHorizontalEdgeReached = false; // LC-Note: Reset along with the deltas.

        post(() -> snapToWidget(true));
        // Fold: the frame goes once the resize is done (a new touch on a handle keeps it)
        removeCallbacks(mFoldIdleClose);
        postDelayed(mFoldIdleClose, FOLD_IDLE_CLOSE_MS);
    }

    /**
     * Returns the rect of this view when the frame is snapped around the widget, with the bounds
     * relative to the {@link DragLayer}.
     */
    private void getSnappedRectRelativeToDragLayer(@NonNull Rect out) {
        float scale = mWidgetView.getScaleToFit();
        if (FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()) {
            getViewRectRelativeToDragLayer(out);
        } else {
            mDragLayer.getViewRectRelativeToSelf(mWidgetView, out);
        }

        int width = 2 * mBackgroundPadding + Math.round(scale * out.width());
        int height = 2 * mBackgroundPadding + Math.round(scale * out.height());
        int x = out.left - mBackgroundPadding;
        int y = out.top - mBackgroundPadding;

        out.left = x;
        out.top = y;
        out.right = out.left + width;
        out.bottom = out.top + height;
    }

    private void getViewRectRelativeToDragLayer(@NonNull Rect out) {
        int[] afterPos = getViewPosRelativeToDragLayer();
        out.set(afterPos[0], afterPos[1], afterPos[0] + mWidgetViewNewRect.width(),
                afterPos[1] + mWidgetViewNewRect.height());
    }

    /** Returns the relative x and y values of the widget view after the layout transition */
    private int[] getViewPosRelativeToDragLayer() {
        mDragLayer.getLocationInWindow(sDragLayerLoc);
        int x = sDragLayerLoc[0];
        int y = sDragLayerLoc[1];

        if (mWidgetViewWindowPos == null) {
            mWidgetViewWindowPos = new int[2];
            mWidgetView.getLocationInWindow(mWidgetViewWindowPos);
        }

        int leftOffset = mWidgetViewNewRect.left - mWidgetViewOldRect.left;
        int topOffset = mWidgetViewNewRect.top - mWidgetViewOldRect.top;

        return new int[] {mWidgetViewWindowPos[0] - x + leftOffset,
                mWidgetViewWindowPos[1] - y + topOffset};
    }

    private void snapToWidget(boolean animate) {
        // The widget is guaranteed to be attached to the cell layout at this point, thus setting
        // the transition here
        if (FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()
                && mWidgetView.getLayoutTransition() == null) {
            final LayoutTransition transition = new LayoutTransition();
            transition.setDuration(RESIZE_TRANSITION_DURATION_MS);
            transition.enableTransitionType(LayoutTransition.CHANGING);
            mWidgetView.setLayoutTransition(transition);
        }

        getSnappedRectRelativeToDragLayer(sTmpRect);
        int newWidth = sTmpRect.width();
        int newHeight = sTmpRect.height();
        int newX = sTmpRect.left;
        int newY = sTmpRect.top;

        // We need to make sure the frame's touchable regions lie fully within the bounds of the
        // DragLayer. We allow the actual handles to be clipped, but we shift the touch regions
        // down accordingly to provide a proper touch target.
        if (newY < 0) {
            // In this case we shift the touch region down to start at the top of the DragLayer
            mTopTouchRegionAdjustment = -newY;
        } else {
            mTopTouchRegionAdjustment = 0;
        }
        if (newY + newHeight > mDragLayer.getHeight()) {
            // In this case we shift the touch region up to end at the bottom of the DragLayer
            mBottomTouchRegionAdjustment = -(newY + newHeight - mDragLayer.getHeight());
        } else {
            mBottomTouchRegionAdjustment = 0;
        }

        final DragLayer.LayoutParams lp = (DragLayer.LayoutParams) getLayoutParams();
        final CellLayout pairedCellLayout;
        if (mCellLayout.getParent() instanceof Workspace) {
            Workspace<?> workspace = (Workspace<?>) mCellLayout.getParent();
            pairedCellLayout = workspace.getScreenPair(mCellLayout);
        } else {
            pairedCellLayout = null;
        }
        if (!animate) {
            lp.width = newWidth;
            lp.height = newHeight;
            lp.x = newX;
            lp.y = newY;
            for (int i = 0; i < HANDLE_COUNT; i++) {
                mDragHandles[i].setAlpha(1f);
            }
            if (pairedCellLayout != null) {
                updateInvalidResizeEffect(mCellLayout, pairedCellLayout, /* alpha= */ 1f,
                        /* springLoadedProgress= */ 0f);
            }
            requestLayout();
        } else {
            ObjectAnimator oa = ObjectAnimator.ofPropertyValuesHolder(lp,
                    PropertyValuesHolder.ofInt(LAYOUT_WIDTH, lp.width, newWidth),
                    PropertyValuesHolder.ofInt(LAYOUT_HEIGHT, lp.height, newHeight),
                    PropertyValuesHolder.ofInt(LAYOUT_X, lp.x, newX),
                    PropertyValuesHolder.ofInt(LAYOUT_Y, lp.y, newY));
            mFirstFrameAnimatorHelper.addTo(oa).addUpdateListener(a -> requestLayout());

            AnimatorSet set = new AnimatorSet();
            set.play(oa);
            for (int i = 0; i < HANDLE_COUNT; i++) {
                set.play(mFirstFrameAnimatorHelper.addTo(
                        ObjectAnimator.ofFloat(mDragHandles[i], ALPHA, 1f)));
            }
            if (pairedCellLayout != null) {
                updateInvalidResizeEffect(mCellLayout, pairedCellLayout, /* alpha= */ 1f,
                        /* springLoadedProgress= */ 0f, /* animatorSet= */ set);
            }
            set.setDuration(SNAP_DURATION_MS);
            set.start();
        }

        setFocusableInTouchMode(true);
        requestFocus();
    }

    @Override
    public boolean onKey(View v, int keyCode, KeyEvent event) {
        // Clear the frame and give focus to the widget host view when a directional key is pressed.
        if (shouldConsume(keyCode)) {
            close(false);
            mWidgetView.requestFocus();
            return true;
        }
        return false;
    }

    private boolean handleTouchDown(MotionEvent ev) {
        Rect hitRect = new Rect();
        int x = (int) ev.getX();
        int y = (int) ev.getY();

        getHitRect(hitRect);
        if (hitRect.contains(x, y)) {
            if (beginResizeIfPointInRegion(x - getLeft(), y - getTop())) {
                mXDown = x;
                mYDown = y;
                return true;
            }
        }
        return false;
    }

    private boolean isTouchOnReconfigureButton(MotionEvent ev) {
        int xFrame = (int) ev.getX() - getLeft();
        int yFrame = (int) ev.getY() - getTop();
        mReconfigureButton.getHitRect(sTmpRect);
        return sTmpRect.contains(xFrame, yFrame);
    }

    @Override
    public boolean onControllerTouchEvent(MotionEvent ev) {
        int action = ev.getAction();
        int x = (int) ev.getX();
        int y = (int) ev.getY();

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                return handleTouchDown(ev);
            case MotionEvent.ACTION_MOVE:
                visualizeResizeForDelta(x - mXDown, y - mYDown);
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                visualizeResizeForDelta(x - mXDown, y - mYDown);
                onTouchUp();
                mXDown = mYDown = 0;
                break;
        }
        return true;
    }

    @Override
    public boolean onControllerInterceptTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN && handleTouchDown(ev)) {
            return true;
        }
        // Keep the resize frame open but let a click on the reconfigure button fall through to the
        // button's OnClickListener.
        if (isTouchOnReconfigureButton(ev)) {
            return false;
        }
        close(false);
        return false;
    }

    @Override
    protected void handleClose(boolean animate) {
        // Fold: a close from inside this one (the removal below detaches the frame, which hides
        // its window) is ignored instead of removing the frame again and again (StackOverflowError).
        if (!mFoldCloseGate.begin()) {
            android.util.Log.w("FoldWidget", "resize frame: a second close while closing, ignored");
            return;
        }
        try {
            mIsOpen = false; // Fold: closed from here on, for every callback the removal fires
            if (FeatureFlags.ENABLE_WIDGET_TRANSITION_FOR_RESIZING.get()) {
                mWidgetView.clearCellChildViewPreLayoutListener();
                mWidgetView.setLayoutTransition(null);
            }
            removeCallbacks(mFoldIdleClose);
            mWidgetView.removeOnAttachStateChangeListener(mFoldWidgetAttach);
            mWidgetView.removeOnLayoutChangeListener(mWidgetViewLayoutListener);
            if (getParent() == mDragLayer) mDragLayer.removeView(this);
            if (mCellLayout != null) {
                mCellLayout.setFoldShowFineDots(false); // Fold
                mCellLayout.setFoldGuides(null); // Fold: DIY alignment guides
            }
        } finally {
            mFoldCloseGate.end();
        }
    }

    private void updateInvalidResizeEffect(CellLayout cellLayout, CellLayout pairedCellLayout,
            float alpha, float springLoadedProgress) {
        updateInvalidResizeEffect(cellLayout, pairedCellLayout, alpha,
                springLoadedProgress, /* animatorSet= */ null);
    }

    private void updateInvalidResizeEffect(CellLayout cellLayout, CellLayout pairedCellLayout,
            float alpha, float springLoadedProgress, @Nullable AnimatorSet animatorSet) {
        int childCount = pairedCellLayout.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = pairedCellLayout.getChildAt(i);
            if (animatorSet != null) {
                animatorSet.play(
                        mFirstFrameAnimatorHelper.addTo(
                                ObjectAnimator.ofFloat(child, ALPHA, alpha)));
            } else {
                child.setAlpha(alpha);
            }
        }
        if (animatorSet != null) {
            animatorSet.play(mFirstFrameAnimatorHelper.addTo(
                    ObjectAnimator.ofFloat(cellLayout, SPRING_LOADED_PROGRESS,
                            springLoadedProgress)));
            animatorSet.play(mFirstFrameAnimatorHelper.addTo(
                    ObjectAnimator.ofFloat(pairedCellLayout, SPRING_LOADED_PROGRESS,
                            springLoadedProgress)));
        } else {
            cellLayout.setSpringLoadedProgress(springLoadedProgress);
            pairedCellLayout.setSpringLoadedProgress(springLoadedProgress);
        }

        boolean shouldShowCellLayoutBorder = springLoadedProgress > 0f;
        if (animatorSet != null) {
            animatorSet.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animator) {
                    cellLayout.setIsDragOverlapping(shouldShowCellLayoutBorder);
                    pairedCellLayout.setIsDragOverlapping(shouldShowCellLayoutBorder);
                }
            });
        } else {
            cellLayout.setIsDragOverlapping(shouldShowCellLayoutBorder);
            pairedCellLayout.setIsDragOverlapping(shouldShowCellLayoutBorder);
        }
    }

    @Override
    protected boolean isOfType(int type) {
        return (type & TYPE_WIDGET_RESIZE_FRAME) != 0;
    }

    /**
     * A mutable class for describing the range of two int values.
     */
    private static class IntRange {

        public int start, end;

        public int clamp(int value) {
            return Utilities.boundToRange(value, start, end);
        }

        public void set(int s, int e) {
            start = s;
            end = e;
        }

        /**
         * LC-Note: Same as {@link #set(int, int)}, but widens the range to contain 0 so that
         * clamping a zero delta never moves the edge.
         */
        public void setIncludingZero(int s, int e) {
            set(Math.min(s, 0), Math.max(e, 0));
        }

        public int size() {
            return end - start;
        }

        /**
         * Moves either the start or end edge (but never both) by {@param delta} and  sets the
         * result in {@param out}
         */
        public void applyDelta(boolean moveStart, boolean moveEnd, int delta, IntRange out) {
            out.start = moveStart ? start + delta : start;
            out.end = moveEnd ? end + delta : end;
        }

        /**
         * Applies delta similar to {@link #applyDelta(boolean, boolean, int, IntRange)},
         * with extra conditions.
         * @param minSize minimum size after with the moving edge should not be shifted any further.
         *                For eg, if delta = -3 when moving the endEdge brings the size to less than
         *                minSize, only delta = -2 will applied
         * @param maxSize maximum size after with the moving edge should not be shifted any further.
         *                For eg, if delta = -3 when moving the endEdge brings the size to greater
         *                than maxSize, only delta = -2 will applied
         * @param maxEnd The maximum value to the end edge (start edge is always restricted to 0)
         * @return the amount of increase when endEdge was moves and the amount of decrease when
         * the start edge was moved.
         */
        public int applyDeltaAndBound(boolean moveStart, boolean moveEnd, int delta,
                int minSize, int maxSize, int maxEnd, IntRange out) {
            applyDelta(moveStart, moveEnd, delta, out);
            if (out.start < 0) {
                out.start = 0;
            }
            if (out.end > maxEnd) {
                out.end = maxEnd;
            }
            if (out.size() < minSize) {
                if (moveStart) {
                    out.start = out.end - minSize;
                } else if (moveEnd) {
                    out.end = out.start + minSize;
                }
            }
            if (out.size() > maxSize) {
                if (moveStart) {
                    out.start = out.end - maxSize;
                } else if (moveEnd) {
                    out.end = out.start + maxSize;
                }
            }
            return moveEnd ? out.size() - size() : size() - out.size();
        }
    }

    /**
     * Returns true only if this utility class handles the key code.
     */
    public static boolean shouldConsume(int keyCode) {
        return (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                || keyCode == KeyEvent.KEYCODE_MOVE_HOME || keyCode == KeyEvent.KEYCODE_MOVE_END
                || keyCode == KeyEvent.KEYCODE_PAGE_UP || keyCode == KeyEvent.KEYCODE_PAGE_DOWN);
    }

    @Nullable private ArrowTipView showReconfigurableWidgetEducationTip() {
        Rect rect = new Rect();
        if (!mReconfigureButton.getGlobalVisibleRect(rect)) {
            return null;
        }
        @Px int tipMargin = mLauncher.getResources()
                .getDimensionPixelSize(R.dimen.widget_reconfigure_tip_top_margin);
        return new ArrowTipView(mLauncher, /* isPointingUp= */ true)
                .showAroundRect(
                        getContext().getString(R.string.reconfigurable_widget_education_tip),
                        /* arrowXCoord= */ rect.left + mReconfigureButton.getWidth() / 2,
                        /* rect= */ rect,
                        /* margin= */ tipMargin);
    }

    private boolean hasSeenReconfigurableWidgetEducationTip() {
        return LauncherPrefs.get(getContext()).get(RECONFIGURABLE_WIDGET_EDUCATION_TIP_SEEN)
                || Utilities.isRunningInTestHarness();
    }
}
