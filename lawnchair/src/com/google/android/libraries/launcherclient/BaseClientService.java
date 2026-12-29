package com.google.android.libraries.launcherclient;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;
import app.lawnchair.FeedBridge;

public class BaseClientService implements ServiceConnection {
    private boolean mConnected;
    private final Context mContext;
    private final int mFlags;
    private final ServiceConnection mBridge;

    BaseClientService(Context context, int flags) {
        mContext = context;
        mFlags = withActivityStarts(flags);
        mBridge = FeedBridge.useBridge(context)
                ? new LauncherClientBridge(this, mFlags)
                : this;
    }

    /**
     * Origami: on Android 14+ a bound service may only start activities (a feed story, Share, the
     * feed's settings) while the launcher is in front if the binding allows it. Enhanced Feed's
     * LAUNCHER_INTEGRATION.md asks for this on the overlay binding, bridged or direct.
     */
    static int withActivityStarts(int flags) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return flags | Context.BIND_ALLOW_ACTIVITY_STARTS;
        }
        return flags;
    }

    public final boolean connect() {
        if (!mConnected) {
            try {
                mConnected = mContext.bindService(LauncherClient.getIntent(mContext,
                        FeedBridge.useBridge(mContext)), mBridge, mFlags);
            } catch (Throwable e) {
                Log.e("LauncherClient", "Unable to connect to overlay service", e);
            }
        }
        return mConnected;
    }

    public final void disconnect() {
        if (mConnected) {
            mContext.unbindService(mBridge);
            mConnected = false;
        }
    }

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
    }

    /**
     * Origami: the overlay app was force-stopped, updated or killed hard. Android never
     * reconnects this binding by itself, so report the disconnect, unbind and bind again (which
     * restarts the overlay app's service).
     */
    @Override
    public void onBindingDied(ComponentName name) {
        Log.w("LauncherClient", "overlay binding died: " + name + ", binding again");
        onServiceDisconnected(name);
        // onServiceDisconnected may already have unbound (LauncherClientService does while the
        // launcher is stopped); then onStart binds again later, so don't rebind here.
        if (mConnected) {
            disconnect();
            connect();
        }
    }
}
