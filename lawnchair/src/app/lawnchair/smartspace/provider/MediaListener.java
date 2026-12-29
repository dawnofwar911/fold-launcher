package app.lawnchair.smartspace.provider;

import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.KeyEvent;

import androidx.core.util.Consumer;

import app.lawnchair.NotificationManager;
import app.lawnchair.util.FlowCollector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Paused mode is not supported on Marshmallow because the MediaSession is missing
 * notifications. Without this information, it is impossible to hide on stop.
 */
public class MediaListener extends MediaController.Callback {
    private static final String TAG = "MediaListener";

    private final Context mContext;
    private final Runnable mOnChange;
    private List<MediaNotificationController> mControllers = Collections.emptyList();
    private MediaNotificationController mTracking;
    private final Handler mHandler = new Handler();
    private final FlowCollector<List<StatusBarNotification>> mFlowCollector;
    private List<StatusBarNotification> mNotifications = Collections.emptyList();

    public MediaListener(Context context, Consumer<MediaListener> onChange) {
        mContext = context;
        mOnChange = () -> onChange.accept(this);
        NotificationManager notificationManager = NotificationManager.INSTANCE.get(context);
        mFlowCollector = new FlowCollector<>(
                notificationManager.getNotifications(),
                item -> {
                    mNotifications = item;
                    updateTracking();
                }
        );
    }

    public void onResume() {
        updateTracking();
        mFlowCollector.start();
    }

    public void onPause() {
        updateTracking();
        mFlowCollector.stop();
    }

    public MediaNotificationController getTracking() {
        return mTracking;
    }

    public String getPackage() {
        return mTracking.controller.getPackageName();
    }

    private void updateControllers(List<MediaNotificationController> controllers) {
        for (MediaNotificationController mnc : mControllers) {
            mnc.controller.unregisterCallback(this);
        }
        for (MediaNotificationController mnc : controllers) {
            mnc.controller.registerCallback(this);
        }
        mControllers = controllers;
    }

    /**
     * Fold: how long a session the user paused keeps its card (with a Play button), so pausing
     * from the Glance doesn't make the card vanish under the finger.
     */
    private static final long PAUSED_KEEP_MS = 10 * 60_000L;
    private long mPausedSince = 0L;
    private final Runnable mPausedExpiry = this::updateTracking;

    private void updateTracking() {
        updateControllers(getControllers());
        MediaNotificationController previous = mTracking;
        mTracking = null;
        mHandler.removeCallbacks(mPausedExpiry);

        // The first playing session wins (the controllers are rebuilt on every update).
        for (MediaNotificationController mnc : mControllers) {
            if (mnc.isPlaying()) {
                mTracking = mnc;
                break;
            }
        }

        if (mTracking != null) {
            mPausedSince = 0L;
        } else if (previous != null) {
            // Fold: nothing plays; keep the session we were showing while it is only paused.
            MediaNotificationController same = null;
            for (MediaNotificationController mnc : mControllers) {
                if (mnc.isSameSession(previous)) {
                    same = mnc;
                    break;
                }
            }
            if (same != null && same.isPaused()) {
                long now = SystemClock.elapsedRealtime();
                if (mPausedSince == 0L) mPausedSince = now;
                long left = PAUSED_KEEP_MS - (now - mPausedSince);
                if (left > 0) {
                    mTracking = same;
                    mHandler.postDelayed(mPausedExpiry, left);
                }
            } else {
                mPausedSince = 0L;
            }
        } else {
            mPausedSince = 0L;
        }

        mHandler.removeCallbacks(mOnChange);
        mHandler.post(mOnChange);
    }

    /**
     * Fold: play or pause the tracked session through its transport controls (the old toggle()
     * did nothing for a final click), falling back to the media play/pause key.
     */
    public void playPause() {
        MediaNotificationController tracking = mTracking;
        if (tracking == null) return;
        Log.d(TAG, "Play/pause");
        tracking.playPause();
    }

    private void pressButton(int keyCode) {
        if (mTracking != null) {
            mTracking.pressButton(keyCode);
        }
    }

    void toggle(boolean finalClick) {
        if (!finalClick) {
            Log.d(TAG, "Toggle");
            pressButton(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        }
    }

    void next(boolean finalClick) {
        if (finalClick) {
            Log.d(TAG, "Next");
            pressButton(KeyEvent.KEYCODE_MEDIA_NEXT);
            pressButton(KeyEvent.KEYCODE_MEDIA_PLAY);
        }
    }

    void previous(boolean finalClick) {
        if (finalClick) {
            Log.d(TAG, "Previous");
            pressButton(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            pressButton(KeyEvent.KEYCODE_MEDIA_PLAY);
        }
    }

    private List<MediaNotificationController> getControllers() {
        List<MediaNotificationController> controllers = new ArrayList<>();
        for (StatusBarNotification notif : mNotifications) {
            Bundle extras = notif.getNotification().extras;
            MediaSession.Token notifToken = extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
            if (notifToken != null) {
                MediaController controller = new MediaController(mContext, notifToken);
                controllers.add(new MediaNotificationController(controller, notif));
            }
        }
        return controllers;
    }

    /**
     * Events that refresh the current handler.
     */
    public void onPlaybackStateChanged(PlaybackState state) {
        super.onPlaybackStateChanged(state);
        updateTracking();
    }

    public void onMetadataChanged(MediaMetadata metadata) {
        super.onMetadataChanged(metadata);
        updateTracking();
    }

    public class MediaInfo {

        private CharSequence title;
        private CharSequence artist;
        private CharSequence album;
        // Fold: album art for the 2-row Glance (not part of equals: same track, same card)
        private Bitmap art;

        public Bitmap getArt() {
            return art;
        }

        public CharSequence getTitle() {
            return title;
        }

        public CharSequence getArtist() {
            return artist;
        }

        public CharSequence getAlbum() {
            return album;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            MediaInfo mediaInfo = (MediaInfo) o;
            return Objects.equals(title, mediaInfo.title) && Objects.equals(artist, mediaInfo.artist) && Objects.equals(album, mediaInfo.album);
        }

        @Override
        public int hashCode() {
            return Objects.hash(title, artist, album);
        }
    }

    public class MediaNotificationController {

        private final MediaController controller;
        private final StatusBarNotification sbn;
        private MediaInfo info;

        private MediaNotificationController(MediaController controller, StatusBarNotification sbn) {
            this.controller = controller;
            this.sbn = sbn;
            reloadInfo();
        }

        private boolean hasTitle() {
            return info != null && info.title != null;
        }

        private boolean isPlaying() {
            if (!hasTitle()) return false;
            PlaybackState playbackState = controller.getPlaybackState();
            if (playbackState == null) return false;
            return playbackState.getState() == PlaybackState.STATE_PLAYING;
        }

        private void pressButton(int keyCode) {
            controller.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            controller.dispatchMediaButtonEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        }

        /** Fold: whether this and [other] are the same media session. */
        private boolean isSameSession(MediaNotificationController other) {
            try {
                return other != null && controller.getSessionToken().equals(other.controller.getSessionToken());
            } catch (RuntimeException e) {
                return false;
            }
        }

        /** Fold: paused (not stopped) with a track, so its card can stay with a Play button. */
        private boolean isPaused() {
            if (!hasTitle()) return false;
            PlaybackState playbackState = controller.getPlaybackState();
            return playbackState != null && playbackState.getState() == PlaybackState.STATE_PAUSED;
        }

        /** Fold: whether the session is playing now (for the Play/Pause button). */
        public boolean isPlayingNow() {
            try {
                PlaybackState playbackState = controller.getPlaybackState();
                return playbackState != null && playbackState.getState() == PlaybackState.STATE_PLAYING;
            } catch (RuntimeException e) {
                return false;
            }
        }

        private long actions() {
            try {
                PlaybackState playbackState = controller.getPlaybackState();
                return playbackState != null ? playbackState.getActions() : 0L;
            } catch (RuntimeException e) {
                return 0L;
            }
        }

        /** Fold: the session can play or pause (sessions that declare no actions are assumed to). */
        public boolean canPlayPause() {
            long actions = actions();
            if (actions == 0L) return true;
            long wanted = isPlayingNow()
                    ? PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                    : PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE;
            return (actions & wanted) != 0L;
        }

        /** Fold: the session supports skipping to the next track. */
        public boolean canSkipNext() {
            return (actions() & PlaybackState.ACTION_SKIP_TO_NEXT) != 0L;
        }

        /** Fold: the session's token, for the Glance's Play/Pause and Next buttons. */
        public MediaSession.Token getSessionToken() {
            return controller.getSessionToken();
        }

        /** Fold: the activity the session says opens its UI (may be null). */
        public PendingIntent getSessionActivity() {
            try {
                return controller.getSessionActivity();
            } catch (RuntimeException e) {
                return null;
            }
        }

        private void playPause() {
            try {
                MediaController.TransportControls controls = controller.getTransportControls();
                if (isPlayingNow()) {
                    controls.pause();
                } else {
                    controls.play();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Play/pause through the transport controls failed, sending the key", e);
                pressButton(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            }
        }

        private void reloadInfo() {
            MediaMetadata metadata = controller.getMetadata();
            if (metadata != null) {
                info = new MediaInfo();
                info.title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
                info.artist = metadata.getText(MediaMetadata.METADATA_KEY_ARTIST);
                info.album = metadata.getText(MediaMetadata.METADATA_KEY_ALBUM);
                // Fold: album art for the 2-row Glance
                Bitmap art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                info.art = art != null ? art : metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
            } else if (sbn != null) {
                info = new MediaInfo();
                info.title = sbn.getNotification().extras.getCharSequence(Notification.EXTRA_TITLE);
            }
        }

        public String getPackageName() {
            return controller.getPackageName();
        }

        public StatusBarNotification getSbn() {
            return sbn;
        }

        public MediaInfo getInfo() {
            return info;
        }

        /** Fold: one text from the session's metadata (display subtitle, album...), or null. */
        public CharSequence getMetadataText(String key) {
            try {
                MediaMetadata metadata = controller.getMetadata();
                return metadata != null ? metadata.getText(key) : null;
            } catch (RuntimeException e) {
                return null;
            }
        }

        /**
         * Fold: true when this session plays on another device (a cast or the system's shared
         * controls for one), so the house card for that device is the same playback.
         */
        public boolean isRemote() {
            try {
                MediaController.PlaybackInfo playback = controller.getPlaybackInfo();
                return playback != null
                        && playback.getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE;
            } catch (RuntimeException e) {
                return false;
            }
        }
    }
}
