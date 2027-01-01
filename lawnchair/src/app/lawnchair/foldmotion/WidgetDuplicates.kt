package app.lawnchair.foldmotion

import android.appwidget.AppWidgetHostView
import android.util.Log
import android.view.View
import com.android.launcher3.CellLayout
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.LauncherAppWidgetInfo

/**
 * One view per home widget (see WidgetContentTest). 1 Jan 2027 (Alex, cover, recording 11:44):
 * a second, stale host view of the Health widget (its loading layout) sat in the same cell behind
 * the live one. A widget view added to a page first takes any other view of the same item (or
 * the same widget id) off that page ([beforeAdd]); the home check removes any left ([sweep]).
 * Views only: the item stays in the database and on home.
 */
object WidgetDuplicates {

    /** What identifies the home widget a view shows: its item id, else its widget id (pure). */
    data class Key(val itemId: Int, val appWidgetId: Int)

    @JvmStatic
    fun keyOf(tag: Any?, appWidgetId: Int): Key? = when {
        tag is ItemInfo && tag.id >= 0 -> Key(tag.id, (tag as? LauncherAppWidgetInfo)?.appWidgetId ?: appWidgetId)
        appWidgetId > 0 -> Key(-1, appWidgetId)
        else -> null
    }

    /** Whether [a] and [b] are views of the same home widget (same item, or the same widget id). */
    @JvmStatic
    fun sameWidget(a: Key, b: Key): Boolean =
        (a.itemId >= 0 && a.itemId == b.itemId) || (a.appWidgetId > 0 && a.appWidgetId == b.appWidgetId)

    /**
     * Of [n] views of one widget, the index to keep: the one the widget host updates
     * ([registered]), else one with content, else the newest (last added, drawn on top).
     */
    @JvmStatic
    fun survivor(registered: List<Boolean>, hasContent: List<Boolean>): Int {
        registered.indexOfLast { it }.takeIf { it >= 0 }?.let { return it }
        hasContent.indexOfLast { it }.takeIf { it >= 0 }?.let { return it }
        return registered.size - 1
    }

    private fun keyOfView(v: View): Key? {
        if (v !is AppWidgetHostView) return null
        return keyOf(v.tag, v.appWidgetId)
    }

    /** Before [child] is added to [layout]: takes other views of the same widget off [layout]. */
    @JvmStatic
    fun beforeAdd(layout: CellLayout, child: View) {
        val key = keyOfView(child) ?: return
        val container = layout.shortcutsAndWidgets ?: return
        for (i in container.childCount - 1 downTo 0) {
            val other = container.getChildAt(i)
            if (other === child) continue
            val k = keyOfView(other) ?: continue
            if (!sameWidget(key, k)) continue
            layout.removeView(other)
            Log.w(
                WidgetContent.TAG,
                WidgetContent.line(
                    WidgetContent.name((other as AppWidgetHostView).appWidgetId, other.appWidgetInfo?.provider),
                    "duplicate view removed (a new view of it was added to the same page; old was " +
                        other.javaClass.simpleName + ")",
                ) + " by " + Throwable().stackTrace.drop(2).take(4).joinToString(" < ") { it.className.substringAfterLast('.') + "." + it.methodName },
            )
        }
    }

    /**
     * Home check: removes every extra view of a widget on [layouts]; [registered] says whether the
     * widget host updates a view. Returns how many were removed.
     */
    @JvmStatic
    fun sweep(layouts: List<CellLayout>, registered: (AppWidgetHostView) -> Boolean, hasContent: (AppWidgetHostView) -> Boolean): Int {
        var removed = 0
        for (layout in layouts) {
            val container = layout.shortcutsAndWidgets ?: continue
            val views = (0 until container.childCount).mapNotNull { container.getChildAt(it) as? AppWidgetHostView }
            val groups = ArrayList<MutableList<AppWidgetHostView>>()
            for (v in views) {
                val k = keyOfView(v) ?: continue
                val g = groups.firstOrNull { keyOfView(it[0])?.let { g0 -> sameWidget(g0, k) } == true }
                if (g != null) g += v else groups += mutableListOf(v)
            }
            for (g in groups) {
                if (g.size < 2) continue
                val keep = g[survivor(g.map(registered), g.map(hasContent))]
                for (v in g) {
                    if (v === keep) continue
                    layout.removeView(v)
                    removed++
                    Log.w(
                        WidgetContent.TAG,
                        WidgetContent.line(
                            WidgetContent.name(v.appWidgetId, v.appWidgetInfo?.provider),
                            "duplicate view removed by the home check (${g.size} views of it in one page; kept the " +
                                (if (registered(keep)) "one the host updates" else if (hasContent(keep)) "one with content" else "newest") + ")",
                        ),
                    )
                }
                layout.markCellsAsOccupiedForView(keep)
            }
        }
        return removed
    }
}
