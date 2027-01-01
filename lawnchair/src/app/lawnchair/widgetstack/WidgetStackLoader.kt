package app.lawnchair.widgetstack

import android.content.ContentValues
import android.util.Log
import android.util.SparseArray
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.Utilities
import com.android.launcher3.model.ModelDbController
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.util.IntArray
import com.android.launcher3.util.IntSparseArrayMap

/**
 * Fold: loader side of widget stacks. Rows come in any order, so a widget can arrive before its
 * stack: both paths meet in [findOrMake], like LoaderCursor.findOrMakeFolder does for folders.
 */
class WidgetStackLoader {

    private val stacks = SparseArray<WidgetStackInfo>()

    fun findOrMake(id: Int): WidgetStackInfo {
        var stack = stacks.get(id)
        if (stack == null) {
            stack = WidgetStackInfo()
            stack.id = id
            stacks.put(id, stack)
        }
        return stack
    }

    fun addChild(stackId: Int, child: LauncherAppWidgetInfo) {
        findOrMake(stackId).add(child)
    }

    /**
     * Runs after every row is processed and dead rows are deleted: sorts each stack, drops stacks
     * that lost their widgets, turns one-widget stacks back into plain widgets and forgets
     * widgets whose stack row is gone (their rows are removed by deleteUnparentedApps).
     */
    fun finalizeStacks(loadedItems: IntSparseArrayMap<ItemInfo>, db: ModelDbController) =
        finalizeStacks(loadedItems, db, writes = true)

    /**
     * Origami: [writes] false for the inner layout's load (separate-layouts plan, M1): the same
     * in memory, but nothing is written or deleted (an empty stack is left out of the model, a
     * one-widget stack stays a stack) until the inner layout's checks are its own (M2).
     */
    fun finalizeStacks(loadedItems: IntSparseArrayMap<ItemInfo>, db: ModelDbController, writes: Boolean) {
        val emptyStacks = IntArray()
        for (i in 0 until stacks.size()) {
            val stack = stacks.valueAt(i)
            val loaded = loadedItems.get(stack.id) === stack
            // Keep only the widgets that made it into the model.
            val alive = stack.contents.filter { loadedItems.get(it.id) === it }
            if (!loaded) {
                // The stack row itself was invalid or deleted; its widgets go with it.
                alive.forEach { loadedItems.remove(it.id) }
                continue
            }
            stack.contents.retainAll(alive.toSet())
            stack.sortByRank()
            when (stack.size()) {
                0 -> emptyStacks.add(stack.id)
                1 -> if (writes) dissolve(stack, stack.contents[0], loadedItems, db)
                else -> {
                    // Every widget shows at the stack's size; the views letterbox the ones that
                    // can't grow or shrink that far.
                    stack.contents.forEach {
                        it.spanX = stack.spanX
                        it.spanY = stack.spanY
                    }
                }
            }
        }
        if (!emptyStacks.isEmpty()) {
            try {
                if (writes) db.delete(Utilities.createDbSelectionQuery(Favorites._ID, emptyStacks), null)
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't delete empty widget stacks", e)
            }
            for (id in emptyStacks.toArray()) loadedItems.remove(id)
        }
        stacks.clear()
    }

    private fun dissolve(
        stack: WidgetStackInfo,
        child: LauncherAppWidgetInfo,
        loadedItems: IntSparseArrayMap<ItemInfo>,
        db: ModelDbController,
    ) {
        try {
            child.container = stack.container
            child.screenId = stack.screenId
            child.cellX = stack.cellX
            child.cellY = stack.cellY
            child.spanX = stack.spanX
            child.spanY = stack.spanY
            child.rank = 0
            val values = ContentValues().apply {
                put(Favorites.CONTAINER, child.container)
                put(Favorites.SCREEN, child.screenId)
                put(Favorites.CELLX, child.cellX)
                put(Favorites.CELLY, child.cellY)
                put(Favorites.SPANX, child.spanX)
                put(Favorites.SPANY, child.spanY)
                put(Favorites.RANK, 0)
            }
            db.update(values, "${Favorites._ID}=${child.id}", null)
            db.delete("${Favorites._ID}=${stack.id}", null)
            loadedItems.remove(stack.id)
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't turn a one-widget stack back into a widget", e)
        }
    }

    companion object {
        private const val TAG = "WidgetStackLoader"

        /** Widget rows inside a stack have the stack's (positive) id as their container. */
        @JvmStatic
        fun isStackChildContainer(container: Int) = container > 0
    }
}
