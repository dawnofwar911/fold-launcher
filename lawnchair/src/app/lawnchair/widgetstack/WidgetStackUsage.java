package app.lawnchair.widgetstack;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import com.android.launcher3.model.data.LauncherAppWidgetInfo;

import java.util.Calendar;
import java.util.List;

/**
 * Fold: the small on-device signal behind a stack's "Smart order" (off by default).
 *
 * <p>Counts taps on each widget of a stack per part of the day (six four-hour buckets), and when
 * the home screen comes back after a while the stack opens on the widget tapped most at this time
 * of day. Nothing leaves the device; counts are keyed by appWidgetId and decay by half once a
 * bucket passes 50 taps so habits can change.
 */
final class WidgetStackUsage {

    private static final String PREFS = "fold_widget_stack_usage";
    private static final int MIN_TAPS = 3;
    private static final int DECAY_AT = 50;

    private WidgetStackUsage() { }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static int bucketNow() {
        return Calendar.getInstance().get(Calendar.HOUR_OF_DAY) / 4;
    }

    private static String key(int appWidgetId, int bucket) {
        return appWidgetId + "_" + bucket;
    }

    static void recordTap(@NonNull Context context, @NonNull LauncherAppWidgetInfo info) {
        if (info.appWidgetId <= 0) return;
        SharedPreferences p = prefs(context);
        String k = key(info.appWidgetId, bucketNow());
        int count = p.getInt(k, 0) + 1;
        if (count > DECAY_AT) count = count / 2;
        p.edit().putInt(k, count).apply();
    }

    /** The index of the widget most used at this time of day, or -1 if there's no clear signal. */
    static int bestIndexNow(@NonNull Context context, @NonNull WidgetStackInfo stack) {
        SharedPreferences p = prefs(context);
        int bucket = bucketNow();
        List<LauncherAppWidgetInfo> contents = stack.getContents();
        int best = -1;
        int bestCount = MIN_TAPS - 1;
        for (int i = 0; i < contents.size(); i++) {
            int count = p.getInt(key(contents.get(i).appWidgetId, bucket), 0);
            if (count > bestCount) {
                bestCount = count;
                best = i;
            }
        }
        return best;
    }

    /** Forgets a widget that was deleted. */
    static void forget(@NonNull Context context, int appWidgetId) {
        SharedPreferences.Editor e = prefs(context).edit();
        for (int b = 0; b < 6; b++) e.remove(key(appWidgetId, b));
        e.apply();
    }
}
