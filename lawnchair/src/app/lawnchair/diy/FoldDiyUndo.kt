package app.lawnchair.diy

import android.view.View
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.data.ItemInfo

/**
 * Fold Launcher: DIY Home's Undo and Redo - the last [MAX] operations of the session (moves,
 * nudges, scales, rotations, alignments, layers, lock, group, remove, stickers, and moves and
 * resizes made with the launcher's own drag and resize frame).
 *
 * An entry is the [FoldDiyItems.State] of every item it touched from before the operation, plus
 * the items it hid (Remove) or showed. Applying an entry captures the items' current states as
 * its inverse, so Undo and Redo are the same move in opposite directions.
 *
 * Remove only hides the item ([hidden]); it is deleted for real when DIY mode ends
 * ([commitRemovals]), so Undo can bring back even a widget. Cleared when DIY mode ends or the
 * precision changes (positions change scale with the grid).
 */
object FoldDiyUndo {

    const val MAX = 50

    /** One item's place and style from before a change (kept for the launcher's own drag/resize). */
    class Snapshot(@JvmField val state: FoldDiyItems.State)

    class Entry(
        val states: List<FoldDiyItems.State>,
        val hide: List<Int> = emptyList(),
        val show: List<Int> = emptyList(),
    ) {
        val isEmpty get() = states.isEmpty() && hide.isEmpty() && show.isEmpty()
    }

    private val undoStack = ArrayDeque<Entry>()
    private val redoStack = ArrayDeque<Entry>()

    /** Items removed in this DIY session (hidden until Done). */
    @JvmStatic
    val hidden = LinkedHashSet<Int>()

    /** Called when Undo/Redo become (un)available, to update the toolbar. */
    @JvmField
    var onChanged: (() -> Unit)? = null

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    /** The item as it is now, from its view when it has one on the desktop. */
    @JvmStatic
    fun capture(info: ItemInfo, view: View?): Snapshot? {
        if (info.container != Favorites.CONTAINER_DESKTOP) return null
        val st = FoldDiyItems.capture(view) ?: FoldDiyItems.State(
            info.id, info.screenId, info.cellX, info.cellY, info.spanX, info.spanY,
            FoldItemStyles.get(info.id) ?: FoldItemStyles.Style(),
        )
        return Snapshot(st)
    }

    /** Records one item's change (the launcher's drag and resize frame). */
    @JvmStatic
    fun push(snapshot: Snapshot?) {
        if (snapshot == null) return
        record(Entry(listOf(snapshot.state)))
    }

    /** Records an operation: [before] is every touched item's state from before it. */
    @JvmStatic
    fun record(entry: Entry) {
        if (entry.isEmpty) return
        undoStack.addLast(entry)
        while (undoStack.size > MAX) undoStack.removeFirst()
        redoStack.clear()
        onChanged?.invoke()
    }

    /** Records the states in [before] whose item differs from it now. */
    @JvmStatic
    fun recordChanged(launcher: Launcher, before: Collection<FoldDiyItems.State>) {
        val changed = before.filter { b ->
            val v = FoldDiyItems.viewFor(launcher, b.id)
            v != null && !b.sameAs(FoldDiyItems.capture(v))
        }
        if (changed.isNotEmpty()) record(Entry(changed))
    }

    @JvmStatic
    fun clear() {
        undoStack.clear()
        redoStack.clear()
        onChanged?.invoke()
    }

    /** Undoes the last operation that can still be undone. Returns false when there was none. */
    @JvmStatic
    fun undo(launcher: Launcher): Boolean = step(launcher, undoStack, redoStack)

    @JvmStatic
    fun redo(launcher: Launcher): Boolean = step(launcher, redoStack, undoStack)

    private fun step(launcher: Launcher, from: ArrayDeque<Entry>, to: ArrayDeque<Entry>): Boolean {
        while (from.isNotEmpty()) {
            val e = from.removeLast()
            val inverse = applyEntry(launcher, e)
            if (inverse != null) {
                to.addLast(inverse)
                while (to.size > MAX) to.removeFirst()
                onChanged?.invoke()
                return true
            }
        }
        onChanged?.invoke()
        return false
    }

    /** Applies [e]; returns its inverse, or null when none of its items is there any more. */
    private fun applyEntry(launcher: Launcher, e: Entry): Entry? {
        val now = ArrayList<FoldDiyItems.State>()
        var any = false
        for (s in e.states) {
            val v = FoldDiyItems.viewFor(launcher, s.id) ?: continue
            val cur = FoldDiyItems.capture(v) ?: continue
            if (FoldDiyItems.apply(launcher, v, s, persist = true)) {
                now += cur
                any = true
            }
        }
        val hid = ArrayList<Int>()
        for (id in e.hide) if (setHidden(launcher, id, true)) hid += id
        val shown = ArrayList<Int>()
        for (id in e.show) if (setHidden(launcher, id, false)) shown += id
        if (!any && hid.isEmpty() && shown.isEmpty()) return null
        FoldDiySelection.prune(launcher)
        return Entry(now, hide = shown, show = hid)
    }

    /** Hides (DIY Remove) or shows an item again. */
    @JvmStatic
    fun setHidden(launcher: Launcher, id: Int, hide: Boolean): Boolean {
        val v = FoldDiyItems.viewFor(launcher, id) ?: return false
        val cl = FoldDiyItems.pageOf(v) ?: return false
        if (hide) {
            if (!hidden.add(id)) return false
            if (v !is FoldStickerView) cl.markCellsAsUnoccupiedForView(v)
            v.visibility = View.GONE
        } else {
            if (!hidden.remove(id)) return false
            v.visibility = View.VISIBLE
            if (v !is FoldStickerView) cl.markCellsAsOccupiedForView(v)
        }
        cl.invalidate()
        return true
    }

    /** Deletes every item removed in this session (Done / leaving DIY mode). */
    @JvmStatic
    fun commitRemovals(launcher: Launcher) {
        val ids = hidden.toList()
        hidden.clear()
        for (id in ids) {
            val v = FoldDiyItems.viewFor(launcher, id) ?: continue
            if (v is FoldStickerView) {
                FoldStickers.delete(launcher, v)
                continue
            }
            val info = v.tag as? ItemInfo ?: continue
            v.visibility = View.VISIBLE
            launcher.removeItem(v, info, true, "Fold DIY remove")
        }
    }
}
