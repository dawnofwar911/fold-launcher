package app.lawnchair.widgetstack;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.LauncherSettings.Favorites;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import com.android.launcher3.util.ContentWriter;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Fold: a One UI style widget stack on the home screen.
 *
 * <p>Stored like a folder: one favorites row with {@link Favorites#ITEM_TYPE_WIDGET_STACK} on the
 * desktop holds the position and span, and every widget in the stack is an ordinary
 * {@link Favorites#ITEM_TYPE_APPWIDGET} row whose container is this row's id and whose rank is
 * its place in the stack. Each widget keeps its own appWidgetId bound to the launcher's host, so
 * the ghost-widget clean-up, backup/restore id remapping and package updates keep working.
 *
 * <p>{@link #options} holds the stack's settings: {@link #FLAG_AUTO_ROTATE},
 * {@link #FLAG_SMART_ORDER} and, in bits 8-15, the auto-rotate interval in minutes.
 */
public class WidgetStackInfo extends ItemInfo {

    public static final int FLAG_AUTO_ROTATE = 1;
    public static final int FLAG_SMART_ORDER = 1 << 1;
    private static final int ROTATE_SHIFT = 8;
    private static final int ROTATE_MASK = 0xFF << ROTATE_SHIFT;
    public static final int DEFAULT_ROTATE_MINUTES = 5;

    public static final Comparator<ItemInfo> RANK_COMPARATOR =
            Comparator.comparingInt(i -> i.rank);

    /** The stack's settings, persisted in the favorites OPTIONS column. */
    public int options;

    /** The widgets in the stack, in rank order. Only touched on the UI thread after loading. */
    private final ArrayList<LauncherAppWidgetInfo> mContents = new ArrayList<>();

    /** The widget showing; not persisted, the stack opens on the first widget after a reload. */
    public transient int activeIndex = 0;

    public WidgetStackInfo() {
        itemType = Favorites.ITEM_TYPE_WIDGET_STACK;
    }

    @NonNull
    public List<LauncherAppWidgetInfo> getContents() {
        return mContents;
    }

    public int size() {
        return mContents.size();
    }

    /** Adds a widget at the end of the stack. Loader and UI thread only. */
    public void add(@NonNull LauncherAppWidgetInfo info) {
        if (!mContents.contains(info)) {
            mContents.add(info);
        }
    }

    public void add(int index, @NonNull LauncherAppWidgetInfo info) {
        mContents.remove(info);
        mContents.add(Math.max(0, Math.min(index, mContents.size())), info);
    }

    public boolean remove(@NonNull ItemInfo info) {
        return mContents.remove(info);
    }

    public void sortByRank() {
        mContents.sort(RANK_COMPARATOR);
    }

    /** Writes rank = position to every widget in memory; callers persist the ones that changed. */
    public void renumber() {
        for (int i = 0; i < mContents.size(); i++) {
            mContents.get(i).rank = i;
        }
    }

    @Nullable
    public LauncherAppWidgetInfo getActive() {
        if (mContents.isEmpty()) return null;
        return mContents.get(Math.max(0, Math.min(activeIndex, mContents.size() - 1)));
    }

    public boolean hasOption(int flag) {
        return (options & flag) != 0;
    }

    public void setOption(int flag, boolean on) {
        options = on ? (options | flag) : (options & ~flag);
    }

    public int getRotateMinutes() {
        int minutes = (options & ROTATE_MASK) >> ROTATE_SHIFT;
        return minutes <= 0 ? DEFAULT_ROTATE_MINUTES : minutes;
    }

    public void setRotateMinutes(int minutes) {
        int clamped = Math.max(1, Math.min(240, minutes));
        options = (options & ~ROTATE_MASK) | (clamped << ROTATE_SHIFT);
    }

    @Override
    public void onAddToDatabase(@NonNull ContentWriter writer) {
        super.onAddToDatabase(writer);
        writer.put(Favorites.OPTIONS, options);
    }

    @Override
    protected String dumpProperties() {
        return super.dumpProperties() + " widgets=" + mContents.size() + " options=" + options;
    }
}
