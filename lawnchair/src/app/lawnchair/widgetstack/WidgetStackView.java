package app.lawnchair.widgetstack;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.util.SparseIntArray;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.RemoteViews;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.CheckLongPressHelper;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.InvariantDeviceProfile;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherAppState;
import com.android.launcher3.LauncherState;
import com.android.launcher3.R;
import com.android.launcher3.Reorderable;
import com.android.launcher3.dragndrop.DragView;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import com.android.launcher3.statemanager.StateManager;
import com.android.launcher3.util.Themes;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.LauncherAppWidgetProviderInfo;
import com.android.launcher3.widget.RoundedCornerEnforcement;
import com.android.launcher3.widget.WidgetManagerHelper;
import com.android.launcher3.widget.util.WidgetSizes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fold: the view of a One UI style widget stack on the home screen.
 *
 * <p>It is a {@link LauncherAppWidgetHostView} so the workspace drags it, reorders it and shows
 * the resize frame for it exactly like a widget, but it is never bound to an appWidgetId of its
 * own: it hosts the real widget views of its {@link WidgetStackInfo} as children and pages
 * between them.
 *
 * <p>Gestures: a horizontal swipe that starts inside the stack pages the stack (the workspace
 * doesn't move); past the first or last widget the stack rubber-bands and springs back rather
 * than handing the gesture to the workspace mid-swipe, which is what One UI does. Vertical swipes
 * are released to the launcher (notifications, app drawer) unless the widget showing scrolls.
 * Taps and long presses go to the widget showing; a long press drags the whole stack.
 *
 * <p>Only the widget showing and its two neighbours have views; the others stay bound to the
 * host but are inflated when the user pages towards them.
 */
public class WidgetStackView extends LauncherAppWidgetHostView
        implements StateManager.StateListener<LauncherState> {

    /** Fold: lays out children of its own; never repaired as one content view. */
    @Override
    protected boolean foldHostsOneContentView() {
        return false;
    }

    private static final String TAG = "WidgetStackView";

    private static final long DOTS_IDLE_MS = 1500;
    private static final long PAGE_ANIM_MS = 360;
    private static final float PAGE_THRESHOLD = 0.3f;
    private static final float EDGE_RESISTANCE = 0.22f;
    private static final long SMART_ORDER_AWAY_MS = 15 * 60 * 1000L;

    private static final PathInterpolator EMPHASIZED_DECELERATE =
            new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);

    private final Launcher mLauncher;
    private WidgetStackInfo mStack;

    /** Views of the widgets near the one showing, by widget item id. */
    private final Map<Integer, View> mChildViews = new HashMap<>();

    // Paging
    private float mOffset; // px the pages are dragged by, + = towards the previous widget
    private ValueAnimator mPageAnim;
    private final int mTouchSlop;
    private final int mMinFlingVelocity;
    private VelocityTracker mVelocityTracker;
    private float mDownX, mDownY;
    private long mDownTime;
    private boolean mGestureDecided;
    private boolean mIsPaging;
    private boolean mTouchOnChild;
    private boolean mActiveScrollable;
    private final CheckLongPressHelper mGapLongPress;

    // Dots
    private final Paint mDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float mDotsAlpha = 0f;
    private ValueAnimator mDotsAnim;
    private final Runnable mHideDots = () -> animateDots(0f);
    private final float mDotSize, mDotActiveWidth, mDotGap, mDotBottom;

    // Edit / drag mode hint (a second card edge peeking under the stack)
    private boolean mShowHint;
    private final Paint mHintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mTmpRect = new RectF();
    private final float mCornerRadius;

    // Auto-rotate / smart order
    private final Runnable mRotate = this::rotateToNext;
    private long mHiddenSince = -1;

    public WidgetStackView(Context context) {
        super(context);
        mLauncher = Launcher.getLauncher(context);
        ViewConfiguration vc = ViewConfiguration.get(context);
        mTouchSlop = vc.getScaledTouchSlop();
        mMinFlingVelocity = vc.getScaledMinimumFlingVelocity() * 4;
        float density = getResources().getDisplayMetrics().density;
        mDotSize = 6 * density;
        mDotActiveWidth = 16 * density;
        mDotGap = 6 * density;
        mDotBottom = 10 * density;
        mDotPaint.setColor(Color.WHITE);
        mDotPaint.setShadowLayer(2 * density, 0, 0.5f * density, 0x66000000);
        mHintPaint.setColor(Color.WHITE);
        float radius = RoundedCornerEnforcement.computeEnforcedRadius(context);
        mCornerRadius = radius > 0 ? radius : 16 * density;
        mGapLongPress = new CheckLongPressHelper(this, v -> performLongClick());
        setWillNotDraw(false);
        setClipChildren(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mCornerRadius);
            }
        });
        setClipToOutline(true);
    }

    /** Called by the item inflater, possibly on a background thread. */
    public static WidgetStackView inflate(@NonNull Launcher launcher, @NonNull WidgetStackInfo info) {
        WidgetStackView view = new WidgetStackView(launcher);
        view.setStackInfo(info);
        view.setFocusable(true);
        return view;
    }

    public void setStackInfo(@NonNull WidgetStackInfo info) {
        mStack = info;
        setTag(info);
        if (mStack.activeIndex >= mStack.size()) mStack.activeIndex = 0;
    }

    @NonNull
    public WidgetStackInfo getStackInfo() {
        return mStack;
    }

    // ---------------------------------------------------------------------------------------
    // Not a real widget: never let AppWidgetHostView replace the children with its own views.

    @Override
    public void updateAppWidget(RemoteViews remoteViews) { }

    @Override
    public void switchToErrorView() { }

    @Override
    public void setColorResources(@Nullable SparseIntArray colors) { }

    @Override
    public void resetColorResources() { }

    @Override
    public void onColorsChanged(SparseIntArray colors) { }

    @Override
    public void updateAppWidgetSize(Bundle newOptions, int minWidth, int minHeight, int maxWidth,
            int maxHeight) { }

    /**
     * The workspace and the resize frame read resize rules from here: the stack resizes freely
     * down to the largest minimum of its widgets, and letterboxes widgets that can't grow.
     */
    @Override
    public AppWidgetProviderInfo getAppWidgetInfo() {
        if (mStack == null) return null;
        // Read on attach (auto-advance check) and on drops; the widgets' limits rarely change.
        long now = SystemClock.uptimeMillis();
        if (mCachedInfo != null && now - mCachedInfoTime < 2000
                && mCachedInfo.spanX == mStack.spanX && mCachedInfo.spanY == mStack.spanY) {
            return mCachedInfo;
        }
        StackProviderInfo info = new StackProviderInfo();
        info.provider = new ComponentName(getContext().getPackageName(),
                WidgetStackView.class.getName());
        info.resizeMode = AppWidgetProviderInfo.RESIZE_BOTH;
        info.autoAdvanceViewId = View.NO_ID;
        InvariantDeviceProfile idp = LauncherAppState.getIDP(getContext());
        int minX = 1, minY = 1;
        for (LauncherAppWidgetInfo child : mStack.getContents()) {
            LauncherAppWidgetProviderInfo p = providerOf(child);
            if (p == null) continue;
            if ((p.resizeMode & AppWidgetProviderInfo.RESIZE_HORIZONTAL) != 0) {
                minX = Math.max(minX, p.minSpanX);
            }
            if ((p.resizeMode & AppWidgetProviderInfo.RESIZE_VERTICAL) != 0) {
                minY = Math.max(minY, p.minSpanY);
            }
        }
        // Origami: separate layouts (M2), the larger screen's grid (inv's grid while off)
        final int[] largest = app.lawnchair.layouts.SeparateLayouts.largestHomeGrid(getContext(), idp);
        info.minSpanX = Math.min(minX, largest[0]);
        info.minSpanY = Math.min(minY, largest[1]);
        info.maxSpanX = largest[0];
        info.maxSpanY = largest[1];
        info.spanX = mStack.spanX;
        info.spanY = mStack.spanY;
        mCachedInfo = info;
        mCachedInfoTime = now;
        return info;
    }

    private StackProviderInfo mCachedInfo;
    private long mCachedInfoTime;

    @Nullable
    private LauncherAppWidgetProviderInfo providerOf(LauncherAppWidgetInfo child) {
        View v = mChildViews.get(child.id);
        if (v instanceof AppWidgetHostView hv
                && hv.getAppWidgetInfo() instanceof LauncherAppWidgetProviderInfo lp) {
            return lp;
        }
        try {
            return new WidgetManagerHelper(getContext())
                    .getLauncherAppWidgetInfo(child.appWidgetId, child.providerName);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Resize rules for the stack; the constructor of the base class is protected. */
    static class StackProviderInfo extends LauncherAppWidgetProviderInfo {
        StackProviderInfo() {
            super();
        }
    }

    // ---------------------------------------------------------------------------------------
    // Children

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // The stack may have been inflated on the loader thread: widget views are made here.
        post(this::ensureChildren);
        try {
            mLauncher.getStateManager().addStateListener(this);
        } catch (RuntimeException e) {
            Log.w(TAG, "No state manager", e);
        }
        updateHintMode();
        scheduleRotation();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        try {
            mLauncher.getStateManager().removeStateListener(this);
        } catch (RuntimeException e) {
            // ignore
        }
        removeCallbacks(mRotate);
        removeCallbacks(mHideDots);
        if (mPageAnim != null) mPageAnim.cancel();
    }

    /** Makes views for the widget showing and its neighbours, and drops the far ones. */
    public void ensureChildren() {
        if (mStack == null) return;
        List<LauncherAppWidgetInfo> contents = mStack.getContents();
        if (contents.isEmpty()) return;
        clampActive();
        int active = mStack.activeIndex;
        ArrayList<LauncherAppWidgetInfo> dead = new ArrayList<>();
        ArrayList<Integer> keep = new ArrayList<>();
        for (int i = 0; i < contents.size(); i++) {
            LauncherAppWidgetInfo child = contents.get(i);
            boolean near = Math.abs(i - active) <= 1
                    // wrap-around neighbours so auto-rotate can slide from last to first
                    || (contents.size() > 2 && (i == 0 && active == contents.size() - 1
                            || i == contents.size() - 1 && active == 0));
            if (!near) continue;
            keep.add(child.id);
            if (mChildViews.containsKey(child.id)) continue;
            View v = null;
            try {
                v = mLauncher.getItemInflater().inflateStackWidget(child);
            } catch (RuntimeException e) {
                Log.e(TAG, "Couldn't inflate widget in stack: " + child, e);
            }
            if (v == null) {
                // The inflater deleted it (provider gone); drop it from the stack too.
                dead.add(child);
                continue;
            }
            attachChildView(child, v);
        }
        // Detach views far from the one showing; their widgets stay bound to the host.
        for (Integer id : new ArrayList<>(mChildViews.keySet())) {
            if (!keep.contains(id)) {
                View v = mChildViews.remove(id);
                if (v != null) removeView(v);
                dropPreview(id); // Fold
            }
        }
        if (!dead.isEmpty()) {
            for (LauncherAppWidgetInfo d : dead) mStack.remove(d);
            WidgetStackController.onChildrenChanged(mLauncher, this);
            return;
        }
        applyPagePositions();
    }

    private void attachChildView(LauncherAppWidgetInfo child, View v) {
        if (v.getParent() instanceof ViewGroup parent) {
            parent.removeView(v);
        }
        v.setTag(child);
        v.setVisibility(VISIBLE);
        v.setAlpha(1f);
        v.setTranslationX(0);
        v.setScaleX(1f);
        v.setScaleY(1f);
        // A long press anywhere on a widget picks up the whole stack.
        v.setOnLongClickListener(x -> performLongClick());
        v.setHapticFeedbackEnabled(false);
        addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        mChildViews.put(child.id, v);
    }

    /**
     * Adopts an existing widget view (the one being dropped, or one just added from the picker)
     * as a child; the widget info must already be in the stack.
     */
    public void adoptChildView(@NonNull LauncherAppWidgetInfo child, @Nullable View v) {
        View old = mChildViews.remove(child.id);
        if (old != null && old != v) removeView(old);
        if (v != null) attachChildView(child, v);
        ensureChildren();
        requestLayout();
    }

    // Fold: previews shown over widgets just added, until their first content arrives
    private static final long PREVIEW_TIMEOUT_MS = 3000;
    private static final long PREVIEW_FADE_MS = 260;
    private final Map<Integer, View> mPreviewViews = new HashMap<>();

    /**
     * Adopts a widget just added from the picker: its preview from the picker shows in its place
     * at once, and the widget crossfades in when its provider sends the first content (or after
     * a few seconds), so its loading layout (often a coloured tile with a spinner) never shows.
     */
    public void adoptChildViewWithPreview(@NonNull LauncherAppWidgetInfo child, @Nullable View v) {
        adoptChildView(child, v);
        View cv = mChildViews.get(child.id);
        if (!(cv instanceof LauncherAppWidgetHostView hv) || hv.foldHasContent()) return;
        LauncherAppWidgetProviderInfo provider =
                hv.getAppWidgetInfo() instanceof LauncherAppWidgetProviderInfo lp ? lp
                        : providerOf(child);
        View preview = provider == null ? null : WidgetPreviews.createPreviewView(getContext(),
                provider, getWidth(), getHeight());
        if (preview == null) return;
        dropPreview(child.id);
        preview.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
        mPreviewViews.put(child.id, preview);
        hv.setAlpha(0f);
        final int id = child.id;
        hv.setFoldOnFirstContent(() -> revealChild(id));
        postDelayed(() -> revealChild(id), PREVIEW_TIMEOUT_MS);
        applyPagePositions();
    }

    private void revealChild(int id) {
        View preview = mPreviewViews.remove(id);
        View cv = mChildViews.get(id);
        if (cv instanceof LauncherAppWidgetHostView hv) hv.setFoldOnFirstContent(null);
        if (preview == null) return;
        if (cv != null) {
            cv.animate().alpha(1f).setDuration(PREVIEW_FADE_MS).start();
        }
        preview.animate().alpha(0f).setDuration(PREVIEW_FADE_MS)
                .withEndAction(() -> removeView(preview)).start();
    }

    private void dropPreview(int id) {
        View preview = mPreviewViews.remove(id);
        if (preview != null) {
            preview.animate().cancel();
            removeView(preview);
        }
        View cv = mChildViews.get(id);
        if (cv != null && cv.getAlpha() < 1f) cv.setAlpha(1f);
        if (cv instanceof LauncherAppWidgetHostView hv) hv.setFoldOnFirstContent(null);
    }

    /**
     * Fold: a bitmap of a widget of the stack as it shows now (for the Edit sheet), or null when
     * it has no laid-out view (widgets far from the one showing aren't inflated).
     */
    @Nullable
    public android.graphics.Bitmap snapshotChild(@NonNull LauncherAppWidgetInfo child,
            int maxWidthPx) {
        View v = mChildViews.get(child.id);
        if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0
                || mPreviewViews.containsKey(child.id)) {
            return null;
        }
        float scale = Math.min(1f, maxWidthPx / (float) v.getWidth());
        int w = Math.max(1, Math.round(v.getWidth() * scale));
        int h = Math.max(1, Math.round(v.getHeight() * scale));
        try {
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h,
                    android.graphics.Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            c.scale(scale, scale);
            v.draw(c);
            return b;
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "Couldn't snapshot a widget of the stack", e);
            return null;
        }
    }

    /** Detaches and returns the view of a widget leaving the stack, if it has one. */
    @Nullable
    public View releaseChildView(@NonNull LauncherAppWidgetInfo child) {
        dropPreview(child.id); // Fold
        View v = mChildViews.remove(child.id);
        if (v != null) {
            removeView(v);
            v.setOnLongClickListener(null);
            v.setTranslationX(0);
            v.setAlpha(1f);
            v.setVisibility(VISIBLE);
        }
        return v;
    }

    /** Re-inflates one widget (a pending widget that finished restoring or whose host started). */
    public void rebindChild(@NonNull LauncherAppWidgetInfo child) {
        View old = mChildViews.remove(child.id);
        if (old != null) removeView(old);
        ensureChildren();
    }

    @Nullable
    public View getChildViewFor(@NonNull LauncherAppWidgetInfo child) {
        return mChildViews.get(child.id);
    }

    @Nullable
    public View getActiveChildView() {
        LauncherAppWidgetInfo active = mStack == null ? null : mStack.getActive();
        return active == null ? null : mChildViews.get(active.id);
    }

    private void clampActive() {
        int n = mStack.size();
        if (n == 0) {
            mStack.activeIndex = 0;
        } else if (mStack.activeIndex < 0 || mStack.activeIndex >= n) {
            mStack.activeIndex = Math.max(0, Math.min(mStack.activeIndex, n - 1));
        }
    }

    // ---------------------------------------------------------------------------------------
    // Layout: every widget fills the stack, unless its provider can't grow that big, in which
    // case it is shown at its largest size, centred (letterboxed).

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (mStack != null) {
            int w = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight();
            int h = MeasureSpec.getSize(heightMeasureSpec) - getPaddingTop() - getPaddingBottom();
            for (LauncherAppWidgetInfo child : mStack.getContents()) {
                View v = mChildViews.get(child.id);
                if (v == null) continue;
                ViewGroup.LayoutParams lp = v.getLayoutParams();
                if (!(lp instanceof FrameLayout.LayoutParams flp)) continue;
                int targetW = ViewGroup.LayoutParams.MATCH_PARENT;
                int targetH = ViewGroup.LayoutParams.MATCH_PARENT;
                if (v instanceof AppWidgetHostView hv
                        && hv.getAppWidgetInfo() instanceof LauncherAppWidgetProviderInfo p) {
                    int spanX = Math.max(1, mStack.spanX);
                    int spanY = Math.max(1, mStack.spanY);
                    // Fold: DIY fine grid, a widget's max size counts in whole cells (as with the
                    // fine grid off), so a stack never shrinks a widget by a sub-cell rounding.
                    int maxX = wholeCells(p.maxSpanX);
                    int maxY = wholeCells(p.maxSpanY);
                    if (maxX > 0 && maxX < spanX) {
                        targetW = spanSize(w, spanX, maxX, true);
                    }
                    if (maxY > 0 && maxY < spanY) {
                        targetH = spanSize(h, spanY, maxY, false);
                    }
                }
                flp.width = targetW;
                flp.height = targetH;
                flp.gravity = Gravity.CENTER;
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** Fold: a span in sub-cells rounded up to whole cells of the DIY fine grid. */
    private static int wholeCells(int span) {
        int m = Math.max(1, app.lawnchair.diy.FineGrid.lastMultiplier);
        if (span <= 0 || m == 1) return span;
        return ((span + m - 1) / m) * m;
    }

    private int spanSize(int total, int span, int targetSpan, boolean horizontal) {
        int border = 0;
        try {
            DeviceProfile dp = mLauncher.getDeviceProfile();
            border = horizontal ? dp.cellLayoutBorderSpacePx.x : dp.cellLayoutBorderSpacePx.y;
        } catch (RuntimeException e) {
            // ignore
        }
        float cell = (total - border * (span - 1)) / (float) span;
        return Math.max(1, Math.round(cell * targetSpan + border * (targetSpan - 1)));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        // The base class may have swapped in an outline matching a widget's background.
        if (!(getOutlineProvider() instanceof StackOutline)) {
            setOutlineProvider(new StackOutline());
        }
        if (!mShowHint) setClipToOutline(true);
        applyPagePositions();
        syncChildSpans();
    }

    private final class StackOutline extends ViewOutlineProvider {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), mCornerRadius);
        }
    }

    /**
     * Resizing the stack (resize frame, accessibility, drop) only updates the stack's row: carry
     * the new span over to every widget, in the model and in each widget's size options.
     */
    private void syncChildSpans() {
        if (mStack == null || mStack.id < 0) return;
        // A stack moves as a block; only the resize frame changes its size.
        mStack.minSpanX = mStack.spanX;
        mStack.minSpanY = mStack.spanY;
        for (LauncherAppWidgetInfo child : mStack.getContents()) {
            if (child.spanX == mStack.spanX && child.spanY == mStack.spanY) continue;
            WidgetStackController.resizeChild(mLauncher, mStack, child, mChildViews.get(child.id));
        }
    }

    // ---------------------------------------------------------------------------------------
    // Paging

    public int getPageCount() {
        return mStack == null ? 0 : mStack.size();
    }

    public int getActiveIndex() {
        return mStack == null ? 0 : mStack.activeIndex;
    }

    private void applyPagePositions() {
        if (mStack == null) return;
        int width = getWidth();
        List<LauncherAppWidgetInfo> contents = mStack.getContents();
        int n = contents.size();
        int active = mStack.activeIndex;
        boolean moving = mIsPaging || mOffset != 0f
                || (mPageAnim != null && mPageAnim.isRunning());
        for (int i = 0; i < n; i++) {
            View v = mChildViews.get(contents.get(i).id);
            if (v == null) continue;
            int rel = i - active;
            if (n > 2 && Math.abs(rel) == n - 1) {
                rel = rel > 0 ? -1 : 1; // wrap-around neighbour
            }
            float tx = rel * width + mOffset;
            v.setTranslationX(tx);
            boolean show = rel == 0 || (moving && Math.abs(tx) < width);
            v.setVisibility(show ? VISIBLE : INVISIBLE);
            View preview = mPreviewViews.get(contents.get(i).id); // Fold
            if (preview != null) {
                preview.setTranslationX(tx);
                preview.setVisibility(show ? VISIBLE : INVISIBLE);
            }
        }
        invalidate();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        handleTouchBookkeeping(ev);
        if (getPageCount() < 2) {
            return mGapLongPress.hasPerformedLongPress();
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // Claim the gesture before the workspace can start paging; released below if
                // it turns out to be vertical.
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (mGestureDecided) return mIsPaging;
                float dx = ev.getX() - mDownX;
                float dy = ev.getY() - mDownY;
                if (Math.abs(dx) > mTouchSlop && Math.abs(dx) > Math.abs(dy) * 1.2f) {
                    startPaging(ev);
                    return true;
                } else if (Math.abs(dy) > mTouchSlop && Math.abs(dy) >= Math.abs(dx)) {
                    mGestureDecided = true;
                    if (!mActiveScrollable && getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                }
                return false;
            }
            default:
                return mIsPaging;
        }
    }

    private void handleTouchBookkeeping(MotionEvent ev) {
        if (mVelocityTracker == null) mVelocityTracker = VelocityTracker.obtain();
        mVelocityTracker.addMovement(ev);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mDownX = ev.getX();
            mDownY = ev.getY();
            mDownTime = SystemClock.uptimeMillis();
            mGestureDecided = false;
            mIsPaging = false;
            View active = getActiveChildView();
            mTouchOnChild = active != null && isInside(active, ev.getX(), ev.getY());
            mActiveScrollable = active instanceof ViewGroup vg && hasScrollingList(vg);
            if (getPageCount() > 1) showDots();
            if (mPageAnim != null && mPageAnim.isRunning()) {
                mPageAnim.cancel();
                settle(0f);
            }
        }
        if (!mTouchOnChild) {
            // Letterbox gaps aren't covered by a widget: long press them here.
            mGapLongPress.onTouchEvent(ev);
        }
        if (action == MotionEvent.ACTION_UP) {
            maybeCountTap(ev);
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            removeCallbacks(mHideDots);
            postDelayed(mHideDots, DOTS_IDLE_MS);
        }
    }

    private static boolean isInside(View v, float x, float y) {
        float lx = x - v.getLeft() - v.getTranslationX();
        float ly = y - v.getTop() - v.getTranslationY();
        return lx >= 0 && ly >= 0 && lx < v.getWidth() && ly < v.getHeight();
    }

    private static boolean hasScrollingList(ViewGroup group) {
        if (group instanceof android.widget.AdapterView) return true;
        for (int i = 0; i < group.getChildCount(); i++) {
            View c = group.getChildAt(i);
            if (c instanceof ViewGroup g && hasScrollingList(g)) return true;
        }
        return false;
    }

    private void startPaging(MotionEvent ev) {
        mGestureDecided = true;
        mIsPaging = true;
        mDownX = ev.getX(); // continue from here so the page doesn't jump by the slop
        cancelLongPress();
        mGapLongPress.cancelLongPress();
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        if (mPageAnim != null) mPageAnim.cancel();
        showDots();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (getPageCount() < 2) {
            handleTouchBookkeepingIfNoIntercept(ev);
            return true;
        }
        // Touches reach here directly in the letterbox gaps (no child under the finger).
        if (ev.getActionMasked() != MotionEvent.ACTION_DOWN) {
            if (mVelocityTracker != null) mVelocityTracker.addMovement(ev);
        } else {
            handleTouchBookkeeping(ev);
        }
        if (!mTouchOnChild && ev.getActionMasked() != MotionEvent.ACTION_DOWN) {
            mGapLongPress.onTouchEvent(ev);
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = ev.getX() - mDownX;
                if (!mIsPaging) {
                    float dy = ev.getY() - mDownY;
                    if (Math.abs(dx) > mTouchSlop && Math.abs(dx) > Math.abs(dy)) {
                        startPaging(ev);
                        dx = 0;
                    } else if (Math.abs(dy) > mTouchSlop && !mGestureDecided) {
                        mGestureDecided = true;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(false);
                        }
                    }
                }
                if (mIsPaging) {
                    setDragOffset(dx);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (mIsPaging) {
                    float vx = 0;
                    if (mVelocityTracker != null) {
                        mVelocityTracker.computeCurrentVelocity(1000);
                        vx = mVelocityTracker.getXVelocity();
                    }
                    finishPaging(ev.getActionMasked() == MotionEvent.ACTION_CANCEL ? 0 : vx,
                            ev.getActionMasked() == MotionEvent.ACTION_CANCEL);
                }
                mIsPaging = false;
                recycleVelocity();
                removeCallbacks(mHideDots);
                postDelayed(mHideDots, DOTS_IDLE_MS);
                if (ev.getActionMasked() == MotionEvent.ACTION_UP) maybeCountTap(ev);
                return true;
            }
            default:
                return true;
        }
    }

    private void handleTouchBookkeepingIfNoIntercept(MotionEvent ev) {
        // Single-widget stack (only while it is being turned back into a widget).
        mGapLongPress.onTouchEvent(ev);
    }

    private void recycleVelocity() {
        if (mVelocityTracker != null) {
            mVelocityTracker.recycle();
            mVelocityTracker = null;
        }
    }

    private void setDragOffset(float dx) {
        int n = getPageCount();
        int active = getActiveIndex();
        int width = Math.max(1, getWidth());
        float offset = dx;
        boolean atStart = active == 0 && offset > 0;
        boolean atEnd = active == n - 1 && offset < 0;
        if (atStart || atEnd) {
            // Rubber band past the ends.
            float max = width * 0.18f;
            offset = Math.signum(offset) * Math.min(max, Math.abs(offset) * EDGE_RESISTANCE);
        } else {
            offset = Math.max(-width, Math.min(width, offset));
        }
        mOffset = offset;
        applyPagePositions();
    }

    private void finishPaging(float velocityX, boolean cancelled) {
        int n = getPageCount();
        int active = getActiveIndex();
        int width = Math.max(1, getWidth());
        int target = active;
        if (!cancelled) {
            if (Math.abs(velocityX) > mMinFlingVelocity
                    && Math.signum(velocityX) == Math.signum(mOffset)) {
                target = velocityX < 0 ? active + 1 : active - 1;
            } else if (-mOffset / width > PAGE_THRESHOLD) {
                target = active + 1;
            } else if (mOffset / width > PAGE_THRESHOLD) {
                target = active - 1;
            }
        }
        target = Math.max(0, Math.min(n - 1, target));
        if (target != active) {
            // Re-base the offset on the new page, then settle it to 0.
            mOffset += (target - active) * width;
            setActiveIndexInternal(target);
            performPageHaptic();
        }
        settle(Math.abs(velocityX));
    }

    private void settle(float velocity) {
        if (mPageAnim != null) mPageAnim.cancel();
        float from = mOffset;
        if (from == 0f) {
            applyPagePositions();
            return;
        }
        mPageAnim = ValueAnimator.ofFloat(from, 0f);
        long duration = PAGE_ANIM_MS;
        if (velocity > 0 && getWidth() > 0) {
            duration = (long) Math.max(180, Math.min(PAGE_ANIM_MS,
                    1000f * Math.abs(from) / Math.max(velocity, 1f) * 2.2f));
        }
        mPageAnim.setDuration(duration);
        mPageAnim.setInterpolator(EMPHASIZED_DECELERATE);
        mPageAnim.addUpdateListener(a -> {
            mOffset = (float) a.getAnimatedValue();
            applyPagePositions();
        });
        mPageAnim.addListener(new AnimatorListenerAdapter() {
            private boolean mCancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                mCancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!mCancelled) {
                    mOffset = 0f;
                }
                applyPagePositions();
                ensureChildren();
            }
        });
        mPageAnim.start();
    }

    private void setActiveIndexInternal(int index) {
        if (mStack == null) return;
        mStack.activeIndex = index;
        ensureChildren();
        View active = getActiveChildView();
        if (active != null) {
            CharSequence desc = active.getContentDescription();
            announceForAccessibility(getResources().getString(
                    R.string.fold_widget_stack_page_announce, index + 1, getPageCount()));
            if (desc != null) setContentDescription(desc);
        }
        showDots();
        scheduleRotation();
    }

    /** Shows widget {@code index}: slides to a neighbour, fades for a longer jump. */
    public void showPage(int index, boolean animate) {
        int n = getPageCount();
        if (n == 0) return;
        index = Math.max(0, Math.min(n - 1, index));
        int active = getActiveIndex();
        if (index == active) {
            ensureChildren();
            return;
        }
        int width = Math.max(1, getWidth());
        boolean neighbour = Math.abs(index - active) == 1
                || (n > 2 && Math.abs(index - active) == n - 1);
        if (!animate || !isAttachedToWindow() || !isShown()) {
            mOffset = 0;
            setActiveIndexInternal(index);
            applyPagePositions();
            return;
        }
        if (neighbour) {
            boolean forward = n == 2
                    ? index > active
                    : index == active + 1 || (active == n - 1 && index == 0);
            mOffset = forward ? width : -width;
            setActiveIndexInternal(index);
            settle(0f);
        } else {
            mOffset = 0;
            setActiveIndexInternal(index);
            View v = getActiveChildView();
            applyPagePositions();
            if (v != null) {
                v.setAlpha(0f);
                v.animate().alpha(1f).setDuration(250).start();
            }
        }
    }

    private void performPageHaptic() {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK,
                HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
    }

    @Override
    public void cancelLongPress() {
        super.cancelLongPress();
        mGapLongPress.cancelLongPress();
    }

    @Override
    public void onTouchComplete() {
        super.onTouchComplete();
        if (!mGapLongPress.hasPerformedLongPress()) mGapLongPress.cancelLongPress();
    }

    // ---------------------------------------------------------------------------------------
    // Accessibility: scroll forward/backward pages the stack.

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        int n = getPageCount();
        if (n > 1) {
            if (getActiveIndex() < n - 1) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            }
            if (getActiveIndex() > 0) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            }
            info.setScrollable(true);
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD && getActiveIndex() < getPageCount() - 1) {
            showPage(getActiveIndex() + 1, true);
            return true;
        }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD && getActiveIndex() > 0) {
            showPage(getActiveIndex() - 1, true);
            return true;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    // ---------------------------------------------------------------------------------------
    // Drawing: page dots and the edit-mode hint.

    private void showDots() {
        removeCallbacks(mHideDots);
        animateDots(1f);
        postDelayed(mHideDots, DOTS_IDLE_MS);
    }

    private void animateDots(float to) {
        if (mDotsAnim != null) mDotsAnim.cancel();
        if (mDotsAlpha == to) return;
        mDotsAnim = ValueAnimator.ofFloat(mDotsAlpha, to);
        mDotsAnim.setDuration(to > 0 ? 150 : 300);
        mDotsAnim.addUpdateListener(a -> {
            mDotsAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        mDotsAnim.start();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (mShowHint && getPageCount() > 1) {
            drawStackHint(canvas);
        }
        super.dispatchDraw(canvas);
        int n = getPageCount();
        if (n > 1 && (mDotsAlpha > 0f || mShowHint)) {
            drawDots(canvas, n, mShowHint ? 1f : mDotsAlpha);
        }
    }

    private void drawStackHint(Canvas canvas) {
        float density = getResources().getDisplayMetrics().density;
        float w = getWidth();
        float h = getHeight();
        float peek = 6 * density;
        int save = canvas.save();
        canvas.clipRect(0, h - 1, w, h + peek * 2 + 1);
        // Two card edges peeking under the stack, the further one fainter.
        mHintPaint.setAlpha(60);
        mTmpRect.set(w * 0.12f, h - mCornerRadius * 2, w * 0.88f, h + peek * 2);
        canvas.drawRoundRect(mTmpRect, mCornerRadius, mCornerRadius, mHintPaint);
        mHintPaint.setAlpha(110);
        mTmpRect.set(w * 0.06f, h - mCornerRadius * 2, w * 0.94f, h + peek);
        canvas.drawRoundRect(mTmpRect, mCornerRadius, mCornerRadius, mHintPaint);
        canvas.restoreToCount(save);
    }

    private void drawDots(Canvas canvas, int n, float alpha) {
        int width = Math.max(1, getWidth());
        float position = getActiveIndex() - mOffset / width; // continuous page position
        float total = 0;
        float[] widths = new float[n];
        for (int i = 0; i < n; i++) {
            float closeness = Math.max(0f, 1f - Math.abs(i - position));
            widths[i] = mDotSize + (mDotActiveWidth - mDotSize) * closeness;
            total += widths[i];
        }
        total += mDotGap * (n - 1);
        float x = (getWidth() - total) / 2f;
        float cy = getHeight() - mDotBottom - mDotSize / 2f;
        for (int i = 0; i < n; i++) {
            float closeness = Math.max(0f, 1f - Math.abs(i - position));
            mDotPaint.setAlpha((int) (255 * alpha * (0.45f + 0.55f * closeness)));
            mTmpRect.set(x, cy - mDotSize / 2f, x + widths[i], cy + mDotSize / 2f);
            canvas.drawRoundRect(mTmpRect, mDotSize / 2f, mDotSize / 2f, mDotPaint);
            x += widths[i] + mDotGap;
        }
    }

    @Override
    public void onStateTransitionStart(LauncherState toState) {
        updateHintMode();
    }

    @Override
    public void onStateTransitionComplete(LauncherState finalState) {
        updateHintMode();
        scheduleRotation();
    }

    /** The stacked-cards hint shows while editing the home screen or dragging the stack. */
    public void updateHintMode() {
        boolean hint = getParent() instanceof DragView;
        try {
            hint |= mLauncher.isInState(LauncherState.SPRING_LOADED)
                    || mLauncher.isInState(LauncherState.EDIT_MODE);
        } catch (RuntimeException e) {
            // ignore
        }
        if (hint != mShowHint) {
            mShowHint = hint;
            // The hint is drawn just below the stack, outside the rounded clip.
            setClipToOutline(!hint);
            applyPagePositions();
            invalidate();
        }
    }

    /** Hover feedback while a widget is held over this stack to join it. */
    public static void setDropHover(@NonNull View target, boolean hover) {
        if (hover) {
            Context ctx = target.getContext();
            float density = ctx.getResources().getDisplayMetrics().density;
            int accent = Themes.getColorAccent(ctx);
            GradientDrawable d = new GradientDrawable();
            float radius = RoundedCornerEnforcement.computeEnforcedRadius(ctx);
            d.setCornerRadius(radius > 0 ? radius : 16 * density);
            d.setColor(Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent)));
            d.setStroke(Math.round(3 * density), accent);
            target.setForeground(d);
        } else {
            target.setForeground(null);
        }
        // Widgets keep their fit-to-cell scale separately; use the reorder bounce scale.
        if (target instanceof Reorderable r) {
            ValueAnimator anim = ValueAnimator.ofFloat(r.getReorderBounceScale(), hover ? 0.95f : 1f);
            anim.setDuration(160);
            anim.setInterpolator(EMPHASIZED_DECELERATE);
            anim.addUpdateListener(a -> r.setReorderBounceScale((float) a.getAnimatedValue()));
            anim.start();
        }
    }

    // ---------------------------------------------------------------------------------------
    // Auto-rotate and smart order

    public void scheduleRotation() {
        removeCallbacks(mRotate);
        if (mStack == null || !mStack.hasOption(WidgetStackInfo.FLAG_AUTO_ROTATE)
                || getPageCount() < 2 || !isAttachedToWindow()) {
            return;
        }
        postDelayed(mRotate, mStack.getRotateMinutes() * 60_000L);
    }

    private void rotateToNext() {
        if (mStack == null || getPageCount() < 2) return;
        boolean idle = !mIsPaging && (mPageAnim == null || !mPageAnim.isRunning());
        boolean normal;
        try {
            normal = mLauncher.isInState(LauncherState.NORMAL);
        } catch (RuntimeException e) {
            normal = false;
        }
        if (idle && normal && isShown()) {
            int next = (getActiveIndex() + 1) % getPageCount();
            showPage(next, true);
        }
        scheduleRotation();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) {
            mHiddenSince = SystemClock.uptimeMillis();
            removeCallbacks(mRotate);
        } else {
            if (mStack != null && mStack.hasOption(WidgetStackInfo.FLAG_SMART_ORDER)
                    && mHiddenSince > 0
                    && SystemClock.uptimeMillis() - mHiddenSince > SMART_ORDER_AWAY_MS) {
                int best = WidgetStackUsage.bestIndexNow(getContext(), mStack);
                if (best >= 0 && best != getActiveIndex()) showPage(best, false);
            }
            mHiddenSince = -1;
            scheduleRotation();
        }
    }

    private void maybeCountTap(MotionEvent ev) {
        if (mIsPaging || mStack == null) return;
        if (Math.abs(ev.getX() - mDownX) > mTouchSlop || Math.abs(ev.getY() - mDownY) > mTouchSlop) {
            return;
        }
        if (SystemClock.uptimeMillis() - mDownTime > ViewConfiguration.getLongPressTimeout()) {
            return;
        }
        LauncherAppWidgetInfo active = mStack.getActive();
        if (active != null && mStack.hasOption(WidgetStackInfo.FLAG_SMART_ORDER)) {
            WidgetStackUsage.recordTap(getContext(), active);
        }
    }
}
