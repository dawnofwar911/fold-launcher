package com.google.android.libraries.launcherclient;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Point;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Handler.Callback;
import android.os.Looper;
import android.os.Message;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;
import android.view.Window;
import android.view.WindowManager;
import android.view.WindowManager.LayoutParams;

import androidx.annotation.NonNull;

import app.lawnchair.FeedBridge;
import app.lawnchair.FeedBridge.BridgeInfo;
import java.lang.ref.WeakReference;

public class LauncherClient {
    private static int apiVersion = -1;

    private ILauncherOverlay mOverlay;
    public final IScrollCallback mScrollCallback;

    public final BaseClientService mBaseService;
    public final LauncherClientService mLauncherService;

    public final BroadcastReceiver googleInstallListener = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            reconnect();
        }
    };

    private int mActivityState = 0;
    int mServiceState = 0;
    public int mFlags;

    public LayoutParams mLayoutParams;
    public OverlayCallback mOverlayCallback;
    public final Activity mActivity;

    public boolean mDestroyed = false;
    private Bundle mLayoutBundle;

    /**
     * Origami: extra keys added to every windowAttached2 bundle (Glass & blur settings for an
     * overlay feed, see app.lawnchair.feed.FeedGlassExtras). Null: none.
     */
    public interface AttachExtras {
        Bundle get();
    }

    private AttachExtras mAttachExtras;

    private static final String FEED_TAG = "FoldFeed";

    /**
     * Origami: the client whose launcher window the overlay is attached to now. The overlay binder
     * is shared by every launcher activity (LauncherClientService is a process singleton), and the
     * overlay keeps one window per windowAttached, so a client that attaches first detaches the one
     * before it: exactly one overlay window per process, whatever order activities come and go in.
     */
    private static WeakReference<LauncherClient> sAttached = new WeakReference<>(null);

    /** Origami: whether windowAttached(2) went out for this client's window and wasn't undone. */
    private boolean mWindowAttached;

    /** Origami: the last feed progress the overlay sent this client (0 home, 1 feed). */
    float mLastProgress;

    /**
     * Origami: whether a feed window is attached to a launcher window now (the home guard: a
     * launcher showing feed progress with no feed window left is stuck, see HomeGuard).
     */
    public static boolean foldIsWindowAttached() {
        LauncherClient c = sAttached.get();
        return c != null && c.mWindowAttached && !c.mDestroyed;
    }

    private final String mId = Integer.toHexString(System.identityHashCode(this));

    public void setAttachExtras(AttachExtras extras) {
        mAttachExtras = extras;
    }

    /**
     * Origami: sends windowAttached2 again on the same window with a fresh bundle (the extras
     * changed, or the launcher moved to the other screen). Nothing when not attached.
     */
    public final void resendAttach() {
        if (mLayoutParams != null && mOverlay != null && apiVersion >= 3) {
            exchangeConfig();
        }
    }

    public static class OverlayCallback extends ILauncherOverlayCallback.Stub implements Callback {
        public LauncherClient mClient;
        private final Handler mUIHandler = new Handler(Looper.getMainLooper(), this);
        public Window mWindow;
        private boolean mWindowHidden = false;
        public WindowManager mWindowManager;
        int mWindowShift;

        public void destroy() {
            mClient = null;
            mWindow = null;
            mWindowManager = null;
            mUIHandler.removeCallbacksAndMessages(null);
        }

        @Override
        public final void overlayScrollChanged(float f) {
            mUIHandler.removeMessages(2);
            Message.obtain(mUIHandler, 2, f).sendToTarget();
            if (f > 0f && mWindowHidden) {
                mWindowHidden = false;
            }
        }

        @Override
        public final void overlayStatusChanged(int i) {
            Message.obtain(mUIHandler, 4, i, 0).sendToTarget();
        }

        @Override
        public boolean handleMessage(@NonNull Message message) {
            if (mClient == null) {
                return true;
            }

            switch (message.what) {
                case 2:
                    if ((mClient.mServiceState & 1) != 0) {
                        float floatValue = (float) message.obj;
                        mClient.mLastProgress = floatValue;
                        mClient.mScrollCallback.onOverlayScrollChanged(floatValue);
                    }
                    return true;
                case 3:
                    WindowManager.LayoutParams attributes = mWindow.getAttributes();
                    if ((Boolean) message.obj) {
                        attributes.x = mWindowShift;
                        attributes.flags |= 512;
                    } else {
                        attributes.x = 0;
                        attributes.flags &= -513;
                    }
                    mWindowManager.updateViewLayout(mWindow.getDecorView(), attributes);
                    return true;
                case 4:
                    mClient.setServiceState(message.arg1);
                    if (mClient.mScrollCallback instanceof ISerializableScrollCallback) {
                        ((ISerializableScrollCallback) mClient.mScrollCallback).setPersistentFlags(message.arg1);
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    public LauncherClient(Activity activity, IScrollCallback scrollCallback, StaticInteger flags) {
        mActivity = activity;
        mScrollCallback = scrollCallback;
        mBaseService = new BaseClientService(activity, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
        mFlags = flags.mData;

        mLauncherService = LauncherClientService.getInstance(activity);
        mLauncherService.mClient = new WeakReference<>(this);
        mOverlay = mLauncherService.mOverlay;

        registerPackageListener();

        if (apiVersion <= 0) {
            loadApiVersion(activity);
        }

        connect();
        if (mActivity.getWindow() != null &&
                mActivity.getWindow().peekDecorView() != null &&
                mActivity.getWindow().peekDecorView().isAttachedToWindow()) {
            onAttachedToWindow();
        }
    }

    /** Returns whether the flag changed (Origami: so callers only reconnect on a real change). */
    public boolean setEnableFeed(boolean enable) {
        int old = mFlags;
        if (enable) {
            mFlags |= 1;
        } else {
            mFlags &= ~1;
        }
        return old != mFlags;
    }

    public final void onAttachedToWindow() {
        if (!mDestroyed) {
            setLayoutParams(mActivity.getWindow().getAttributes());
        }
    }

    public final void onDetachedFromWindow() {
        if (!mDestroyed) {
            setLayoutParams(null);
        }
    }

    public final void onResume() {
        if (!mDestroyed) {
            mActivityState |= 2;
            claimOverlay();
            if (mOverlay != null && mLayoutParams != null) {
                try {
                    if (apiVersion < 4) {
                        mOverlay.onResume();
                    } else {
                        mOverlay.setActivityState(mActivityState);
                    }
                } catch (RemoteException ignored) {
                }
            }
        }
    }

    public final void onPause() {
        if (!mDestroyed) {
            mActivityState &= -3;
            if (mOverlay != null && mLayoutParams != null) {
                try {
                    if (apiVersion < 4) {
                        mOverlay.onPause();
                    } else {
                        mOverlay.setActivityState(mActivityState);
                    }
                } catch (RemoteException ignored) {
                }
            }
        }
    }

    public final void onStart() {
        Log.i("FEED", "1");
        if (!mDestroyed) {
            Log.i("FEED", "2");
            mLauncherService.setStopped(false);
            connect();
            mActivityState |= 1;
            claimOverlay();
            if (mOverlay != null && mLayoutParams != null) {
                try {
                    mOverlay.setActivityState(mActivityState);
                } catch (RemoteException ignored) {
                }
            }
        }
    }

    public final void onStop() {
        if (!mDestroyed) {
            mLauncherService.setStopped(true);
            mBaseService.disconnect();
            mActivityState &= -2;
            if (!(mOverlay == null || mLayoutParams == null)) {
                try {
                    mOverlay.setActivityState(mActivityState);
                } catch (RemoteException ignored) {
                }
            }
        }
    }

    /**
     * Origami: the started (or resumed) launcher activity owns the overlay. The overlay binder is
     * shared by every launcher activity (LauncherClientService is a process singleton) but only
     * handed to the client constructed last; with two launcher activities alive (both recreated
     * after a settings change, or a second home task) that could be a hidden one, which then got
     * the overlay window while the visible one had no binder and its swipes went nowhere. Take
     * the shared binder and attach through it (exchangeConfig detaches the other client first).
     */
    private void claimOverlay() {
        mLauncherService.mClient = new WeakReference<>(this);
        ILauncherOverlay shared = mLauncherService.mOverlay;
        if (shared == null) return;
        if (mOverlay == null || mOverlay.asBinder() != shared.asBinder()) {
            Log.i(FEED_TAG, "overlay: client " + mId + " claims the overlay");
            setOverlay(shared);
        } else if (!mWindowAttached && mLayoutParams != null) {
            Log.i(FEED_TAG, "overlay: client " + mId + " attaches its window");
            exchangeConfig();
        }
    }

    public void onDestroy() {
        // Origami: the window is removed after onDestroy, when onDetachedFromWindow is already
        // ignored (mDestroyed), so the overlay was never told and kept this window next to the
        // recreated launcher's one (two overlay windows). Detach it here.
        detachWindow("activity destroyed");
        mLayoutParams = null;
        mDestroyed = true;
        try {
            mActivity.unregisterReceiver(googleInstallListener);
        } catch (Exception ignored) {
            // LC-Ignored
        }
        mPackageListenerRegistered = false;
        if (mOverlayCallback != null) {
            mOverlayCallback.destroy();
            mOverlayCallback = null;
        }
        if (mLauncherService.mClient != null && mLauncherService.mClient.get() == this) {
            mLauncherService.mClient = null;
        }
        mBaseService.disconnect();
    }

    private void connect() {
        if (!mDestroyed && (!mLauncherService.connect() || !mBaseService.connect())) {
            mActivity.runOnUiThread(() -> setServiceState(0));
        }
    }

    public void reconnect() {
        // Origami: detach before unbinding, so the rebind attaches one fresh window instead of
        // leaving the old one behind; and drop the shared binder, which an explicit unbind never
        // clears (onServiceDisconnected isn't called), so no client attaches through a stale one.
        detachWindow("reconnect");
        mOverlay = null;
        mBaseService.disconnect();
        mLauncherService.disconnect();
        mLauncherService.mOverlay = null;
        Log.i(FEED_TAG, "overlay: reconnect client " + mId);
        LauncherClient.loadApiVersion(mActivity);
        // Origami: the selected provider may have changed, so watch its package from now on
        if (!mDestroyed) registerPackageListener();
        if ((mActivityState & 2) != 0) {
            connect();
        }
    }

    public final void setLayoutParams(LayoutParams layoutParams) {
        if (mLayoutParams != layoutParams) {
            mLayoutParams = layoutParams;
            if (mLayoutParams != null) {
                exchangeConfig();
            } else if (mOverlay != null) {
                detachWindow("window detached");
                mOverlay = null;
            }
        }
    }

    public final void exchangeConfig() {
        if (mOverlay != null) {
            try {
                if (mOverlayCallback == null) {
                    mOverlayCallback = new OverlayCallback();
                }
                OverlayCallback overlayCallback = mOverlayCallback;
                overlayCallback.mClient = this;
                overlayCallback.mWindowManager = mActivity.getWindowManager();
                Point point = new Point();
                overlayCallback.mWindowManager.getDefaultDisplay().getRealSize(point);
                overlayCallback.mWindowShift = -Math.max(point.x, point.y);
                overlayCallback.mWindow = mActivity.getWindow();
                LauncherClient previous = sAttached.get();
                if (previous != null && previous != this) {
                    previous.detachWindow("replaced by client " + mId);
                }
                sAttached = new WeakReference<>(this);
                if (!mWindowAttached) {
                    Log.i(FEED_TAG, "overlay: attach client " + mId + " activity "
                            + Integer.toHexString(System.identityHashCode(mActivity)));
                } else {
                    Log.d(FEED_TAG, "overlay: re-send attach on the same window, client " + mId);
                }
                mWindowAttached = true;
                if (apiVersion < 3) {
                    mOverlay.windowAttached(mLayoutParams, mOverlayCallback, mFlags);
                } else {
                    Bundle bundle = new Bundle();
                    bundle.putParcelable("layout_params", mLayoutParams);
                    bundle.putParcelable("configuration", mActivity.getResources().getConfiguration());
                    bundle.putInt("client_options", mFlags);
                    if (mLayoutBundle != null) {
                        bundle.putAll(mLayoutBundle);
                    }
                    if (mAttachExtras != null) {
                        try {
                            Bundle extras = mAttachExtras.get();
                            if (extras != null) {
                                bundle.putAll(extras);
                            }
                        } catch (RuntimeException e) {
                            Log.w("FoldFeed", "Couldn't add the attach extras", e);
                        }
                    }
                    mOverlay.windowAttached2(bundle, mOverlayCallback);
                }
                if (apiVersion >= 4) {
                    mOverlay.setActivityState(mActivityState);
                } else if ((mActivityState & 2) != 0) {
                    mOverlay.onResume();
                } else {
                    mOverlay.onPause();
                }
            } catch (RemoteException ignored) {
            }
        }
    }

    private boolean isConnected() {
        return mOverlay != null;
    }

    public final void startScroll() {
        if (isConnected()) {
            try {
                mOverlay.startScroll();
            } catch (RemoteException ignored) {
            }
        }
    }

    public final void endScroll() {
        if (isConnected()) {
            try {
                mOverlay.endScroll();
            } catch (RemoteException ignored) {
            }
        }
    }

    public final void setScroll(float f) {
        if (isConnected()) {
            try {
                mOverlay.onScroll(f);
            } catch (RemoteException ignored) {
            }
        }
    }

    private int verifyAndGetAnimationFlags(int duration) {
        if ((duration <= 0) || (duration > 2047)) {
            throw new IllegalArgumentException("Invalid duration");
        }
        return 0x1 | duration << 2;
    }

    public final void hideOverlay(boolean feedRunning) {
        if (mOverlay != null) {
            try {
                mOverlay.closeOverlay(feedRunning ? 1 : 0);
            } catch (RemoteException ignored) {
            }
        }
    }

    public final void hideOverlay(int duration) {
        if (mOverlay != null) {
            try {
                mOverlay.closeOverlay(verifyAndGetAnimationFlags(duration));
            } catch (RemoteException ignored) {
            }
        }
    }

    // Only used for accessibility
    public final void showOverlay(boolean feedRunning) {
        if (mOverlay != null) {
            try {
                mOverlay.openOverlay(feedRunning ? 1 : 0);
            } catch (RemoteException ignored) {
            }
        }
    }

    public final boolean startSearch(byte[] bArr, Bundle bundle) {
        if (apiVersion >= 6 && mOverlay != null) {
            try {
                return mOverlay.startSearch(bArr, bundle);
            } catch (Throwable e) {
                Log.e("DrawerOverlayClient", "Error starting session for search", e);
            }
        }
        return false;
    }

    public final void redraw(Bundle layoutBundle) {
        mLayoutBundle = layoutBundle;
        if (mLayoutParams != null && apiVersion >= 7) {
            exchangeConfig();
        }
    }

    public final void redraw() {
        if (mLayoutParams != null && apiVersion >= 7) {
            exchangeConfig();
        }
    }

    /**
     * Origami: tells the overlay this client's window is gone (windowDetached), once; the overlay
     * removes its window for it. Nothing when it isn't attached.
     */
    final void detachWindow(String reason) {
        if (mWindowAttached && mOverlay != null) {
            try {
                mOverlay.windowDetached(mActivity.isChangingConfigurations());
            } catch (RemoteException ignored) {
            }
            Log.i(FEED_TAG, "overlay: detach client " + mId + " (" + reason + ")");
        }
        mWindowAttached = false;
        // Origami: the feed's window goes with this detach, so home must not stay where the feed
        // was (shifted out and faded by its progress). A fold or unfold with the feed open
        // detaches it (reconnect) and nothing sent progress 0 again: a blank home candidate,
        // 31 Dec. Put home back now; the feed sends its own progress again once it attaches.
        if (mLastProgress > 0f) {
            float was = mLastProgress;
            mLastProgress = 0f;
            Log.i(FEED_TAG, "overlay: window detached with the feed at " + was + "; home put back");
            try {
                mActivity.runOnUiThread(() -> mScrollCallback.onOverlayScrollChanged(0f));
            } catch (RuntimeException ignored) {
                // LC-Ignored: activity gone
            }
        }
        if (sAttached.get() == this) {
            sAttached = new WeakReference<>(null);
        }
    }

    final void setOverlay(ILauncherOverlay overlay) {
        if (mWindowAttached && (overlay == null || mOverlay == null
                || overlay.asBinder() != mOverlay.asBinder())) {
            // The service died or was rebound: its window went with the old binder.
            Log.i(FEED_TAG, "overlay: binder changed, client " + mId + " attaches again");
            mWindowAttached = false;
        }
        mOverlay = overlay;
        if (mOverlay == null) {
            setServiceState(0);
        } else if (mLayoutParams != null) {
            exchangeConfig();
        }
    }

    void setServiceState(int serviceState) {
        if (mServiceState != serviceState) {
            mServiceState = serviceState;
            mScrollCallback.onServiceStateChanged((serviceState & 1) != 0);
        }
    }

    static Intent getIntent(Context context, boolean proxy) {
        BridgeInfo bridgeInfo = proxy ? FeedBridge.Companion.getInstance(context).resolveBridge() : null;
        String pkg = context.getPackageName();
        return new Intent("com.android.launcher3.WINDOW_OVERLAY")
                .setPackage(bridgeInfo != null ? bridgeInfo.getPackageName() : "com.google.android.googlequicksearchbox")
                .setData(Uri.parse("app://" +
                                pkg +
                                ":" +
                                Process.myUid())
                        .buildUpon()
                        .appendQueryParameter("v", Integer.toString(7))
                        .appendQueryParameter("cv", Integer.toString(9))
                        .build());
    }

    private static final String GOOGLE_PACKAGE = "com.google.android.googlequicksearchbox";

    /**
     * Origami: the intent the overlay service is bound with, so the API version and the package
     * listener follow the selected feed provider (Enhanced Feed, Lawnfeed...) and not only Google.
     */
    static Intent getBindIntent(Context context) {
        return getIntent(context, FeedBridge.useBridge(context));
    }

    private boolean mPackageListenerRegistered = false;

    /**
     * Origami: (re)registers the package listener for the selected provider's package (and the
     * Google app, the fallback), so installing or updating the provider reconnects the overlay.
     */
    private void registerPackageListener() {
        if (mPackageListenerRegistered) {
            try {
                mActivity.unregisterReceiver(googleInstallListener);
            } catch (Exception ignored) {
                // LC-Ignored
            }
            mPackageListenerRegistered = false;
        }
        String provider = null;
        try {
            provider = getBindIntent(mActivity).getPackage();
        } catch (Throwable t) {
            Log.w(FEED_TAG, "overlay: couldn't resolve the feed provider for the package listener", t);
        }
        IntentFilter intentFilter = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        intentFilter.addDataScheme("package");
        intentFilter.addDataSchemeSpecificPart(GOOGLE_PACKAGE, 0);
        if (provider != null && !provider.equals(GOOGLE_PACKAGE)) {
            intentFilter.addDataSchemeSpecificPart(provider, 0);
        }
        try {
            mActivity.registerReceiver(googleInstallListener, intentFilter);
            mPackageListenerRegistered = true;
            Log.i(FEED_TAG, "overlay: watching package " + (provider != null ? provider : GOOGLE_PACKAGE)
                    + " for installs and updates (ACTION_PACKAGE_ADDED)");
        } catch (Exception e) {
            Log.w(FEED_TAG, "overlay: couldn't register the package listener", e);
        }
    }

    private static void loadApiVersion(Context context) {
        Intent intent;
        try {
            intent = getBindIntent(context);
        } catch (Throwable t) {
            Log.w(FEED_TAG, "overlay: couldn't resolve the feed provider, using Google", t);
            intent = getIntent(context, false);
        }
        ResolveInfo resolveService = context.getPackageManager().resolveService(intent, PackageManager.GET_META_DATA);
        apiVersion = resolveService == null || resolveService.serviceInfo.metaData == null ?
                1 :
                resolveService.serviceInfo.metaData.getInt("service.api.version", 1);
        Log.i(FEED_TAG, "overlay: provider " + intent.getPackage() + " api version " + apiVersion
                + (resolveService == null ? " (service not found)" : ""));
    }
}
