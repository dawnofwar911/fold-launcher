package app.lawnchair.diy

import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.model.data.ItemInfo
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Fold Launcher: DIY Home's operations on the selection - the floating joystick's nudge, lock,
 * remove, group, match size and layers, and the bottom toolbar's align, align to the canvas,
 * distribute, tidy, reset size and reset rotation. Each is one Undo step.
 *
 * Grouped items count as one unit for align, distribute and tidy (they keep their shape). With
 * one unit selected, alignment is to the canvas (the page's item area below the Glance).
 */
object FoldDiyOps {

    const val ALIGN_LEFT = 0
    const val ALIGN_CENTER_H = 1
    const val ALIGN_RIGHT = 2
    const val ALIGN_TOP = 3
    const val ALIGN_CENTER_V = 4
    const val ALIGN_BOTTOM = 5

    private var lastNudgeIds: Set<Int> = emptySet()
    private var lastNudgeAt = 0L

    private class Block(val members: List<Pair<View, FoldDiyItems.State>>, val bounds: RectF)

    private fun selection(): Pair<CellLayout, List<Pair<View, FoldDiyItems.State>>>? {
        val cl = FoldDiySelection.page() ?: return null
        val list = FoldDiySelection.views().mapNotNull { v -> FoldDiyItems.capture(v)?.let { v to it } }
        if (list.isEmpty()) return null
        return cl to list
    }

    private fun locked(list: List<Pair<View, FoldDiyItems.State>>) = list.any { it.second.style.locked }

    /** Applies [changes] (saved) and records Undo for what changed; [record] false to coalesce. */
    private fun commit(launcher: Launcher, before: List<FoldDiyItems.State>, changes: List<Pair<View, FoldDiyItems.State>>, record: Boolean = true) {
        for ((v, st) in changes) FoldDiyItems.apply(launcher, v, st, persist = true)
        if (record) FoldDiyUndo.recordChanged(launcher, before)
        FoldDiySelection.redraw()
        FoldDiyMode.onSelectionMoved()
    }

    private fun units(cl: CellLayout, list: List<Pair<View, FoldDiyItems.State>>): List<Block> {
        val byGroup = LinkedHashMap<Any, MutableList<Pair<View, FoldDiyItems.State>>>()
        for (p in list) {
            val g = p.second.style.groupId
            val key: Any = if (g != 0) "g$g" else "i${p.second.id}"
            byGroup.getOrPut(key) { ArrayList() } += p
        }
        return byGroup.values.map { m -> Block(m, FoldDiySelection.bounds(cl, m.map { it.first })) }
    }

    /** Moves each unit by its pixel delta (rounded to sub-cells, kept inside the page). */
    private fun moveUnits(launcher: Launcher, cl: CellLayout, deltas: List<Pair<Block, Pair<Float, Float>>>): Boolean {
        val before = deltas.flatMap { d -> d.first.members.map { it.second } }
        val top = minOf(cl.foldReservedRows, cl.countY - 1)
        var clamped = false
        val changes = ArrayList<Pair<View, FoldDiyItems.State>>()
        for ((u, d) in deltas) {
            var dx = (d.first / cl.foldPitchX).roundToInt()
            var dy = (d.second / cl.foldPitchY).roundToInt()
            val minX = u.members.minOf { it.second.x }
            val maxX = u.members.maxOf { it.second.x + it.second.spanX }
            val minY = u.members.minOf { it.second.y }
            val maxY = u.members.maxOf { it.second.y + it.second.spanY }
            val cx = dx.coerceIn(-minX, cl.countX - maxX)
            val cy = dy.coerceIn(top - minY, cl.countY - maxY)
            if (cx != dx || cy != dy) clamped = true
            dx = cx
            dy = cy
            for ((v, s) in u.members) changes += v to s.copy(x = s.x + dx, y = s.y + dy)
        }
        commit(launcher, before, changes)
        if (clamped) FoldDiyTouch.flashInvalid()
        return !clamped
    }

    // ---- Joystick ----

    /** D-pad: moves the selection by one sub-cell (repeats while held; one Undo step per hold). */
    @JvmStatic
    fun nudge(launcher: Launcher, dx: Int, dy: Int) {
        val (cl, list) = selection() ?: return
        if (locked(list)) {
            FoldDiyTouch.flashInvalid()
            return
        }
        val ids = list.map { it.second.id }.toSet()
        val now = SystemClock.uptimeMillis()
        val coalesce = ids == lastNudgeIds && now - lastNudgeAt < 1500L
        lastNudgeIds = ids
        lastNudgeAt = now
        val top = minOf(cl.foldReservedRows, cl.countY - 1)
        val minX = list.minOf { it.second.x }
        val maxX = list.maxOf { it.second.x + it.second.spanX }
        val minY = list.minOf { it.second.y }
        val maxY = list.maxOf { it.second.y + it.second.spanY }
        val cx = dx.coerceIn(-minX, cl.countX - maxX)
        val cy = dy.coerceIn(top - minY, cl.countY - maxY)
        if (cx != dx || cy != dy) FoldDiyTouch.flashInvalid()
        if (cx == 0 && cy == 0) return
        commit(launcher, list.map { it.second }, list.map { (v, s) -> v to s.copy(x = s.x + cx, y = s.y + cy) }, record = !coalesce)
    }

    @JvmStatic
    fun isLocked(): Boolean = selection()?.second?.let { locked(it) } == true

    /** Lock / Unlock: locked items can't be moved, resized or turned. */
    @JvmStatic
    fun toggleLock(launcher: Launcher) {
        val (_, list) = selection() ?: return
        val lock = !locked(list)
        commit(launcher, list.map { it.second }, list.map { (v, s) -> v to s.copy(style = s.style.copy(locked = lock)) })
        FoldDiyMode.onSelectionChanged()
    }

    /** Remove: hidden now, deleted when DIY mode ends (Undo brings it back). */
    @JvmStatic
    fun remove(launcher: Launcher) {
        val (_, list) = selection() ?: return
        val ids = ArrayList<Int>()
        for ((_, s) in list) if (FoldDiyUndo.setHidden(launcher, s.id, true)) ids += s.id
        if (ids.isNotEmpty()) FoldDiyUndo.record(FoldDiyUndo.Entry(emptyList(), show = ids))
        FoldDiySelection.clear()
    }

    @JvmStatic
    fun isGrouped(): Boolean {
        val list = selection()?.second ?: return false
        val g = list.first().second.style.groupId
        return list.size > 1 && g != 0 && list.all { it.second.style.groupId == g }
    }

    /** Group / Ungroup: grouped items are selected and moved together. */
    @JvmStatic
    fun toggleGroup(launcher: Launcher) {
        val (_, list) = selection() ?: return
        if (list.size < 2) return
        val g = if (isGrouped()) 0 else FoldItemStyles.newGroupId()
        commit(launcher, list.map { it.second }, list.map { (v, s) -> v to s.copy(style = s.style.copy(groupId = g)) })
        FoldDiyMode.onSelectionChanged()
    }

    /** Match size: every selected item takes the largest one's size (about its own centre). */
    @JvmStatic
    fun matchSize(launcher: Launcher) {
        val (cl, list) = selection() ?: return
        if (list.size < 2) return
        if (locked(list)) {
            FoldDiyTouch.flashInvalid()
            return
        }
        val big = list.maxByOrNull { it.second.spanX * it.second.spanY } ?: return
        val tx = big.second.spanX
        val ty = big.second.spanY
        val top = minOf(cl.foldReservedRows, cl.countY - 1)
        val minSpan = FoldDiyItems.minSpan(cl)
        val changes = list.map { (v, s) ->
            var style = s.style
            var sx = tx
            var sy = ty
            when {
                FoldDiyItems.isWidget(v) -> {
                    val r0 = FoldDiyItems.rectOf(cl, s, RectF())
                    val s0 = if (s.style.widgetScale > 0f) s.style.widgetScale else 1f
                    val a0 = s.style.widgetAspect
                    val boxW = if (a0 > 0f) minOf(r0.width() / s0, a0 * r0.height() / s0) else r0.width() / s0
                    val boxH = if (a0 > 0f) boxW / a0 else r0.height() / s0
                    val bx = s.spanX * cl.foldPitchX - r0.width()
                    val by = s.spanY * cl.foldPitchY - r0.height()
                    val w = tx * cl.foldPitchX - bx
                    val h = ty * cl.foldPitchY - by
                    val sc = minOf(w / boxW, h / boxH).coerceIn(FoldItemStyles.MIN_WIDGET_SCALE, FoldItemStyles.MAX_WIDGET_SCALE)
                    style = style.copy(widgetScale = (sc * 100f).roundToInt() / 100f, widgetAspect = boxW / boxH)
                }
                FoldDiyItems.isSticker(v) -> {}
                else -> {
                    // Icons keep their shape: scale by the width ratio
                    val k = tx.toFloat() / s.spanX
                    val sc = (s.style.iconScale * k).coerceIn(FoldItemStyles.MIN_ICON_SCALE, FoldItemStyles.MAX_ICON_SCALE)
                    style = style.copy(iconScale = sc)
                    sx = max(1, (s.spanX * sc / s.style.iconScale).roundToInt())
                    sy = max(1, (s.spanY * sc / s.style.iconScale).roundToInt())
                }
            }
            sx = max(minSpan.coerceAtMost(sx), sx).coerceAtMost(cl.countX)
            sy = sy.coerceAtMost(cl.countY - top)
            val x = (s.x + (s.spanX - sx) / 2).coerceIn(0, cl.countX - sx)
            val y = (s.y + (s.spanY - sy) / 2).coerceIn(top, cl.countY - sy)
            v to s.copy(x = x, y = y, spanX = sx, spanY = sy, style = style)
        }
        commit(launcher, list.map { it.second }, changes)
    }

    /** Whether a selected item overlaps an unselected one (the joystick shows layer arrows). */
    @JvmStatic
    fun overlapsOthers(): Boolean {
        val cl = FoldDiySelection.page() ?: return false
        val sel = FoldDiySelection.views()
        if (sel.isEmpty()) return false
        val c = cl.shortcutsAndWidgets
        val a = RectF()
        val b = RectF()
        val t = RectF()
        for (i in 0 until c.childCount) {
            val o = c.getChildAt(i)
            if (o in sel || o.visibility != View.VISIBLE || !FoldDiyItems.isDesktopItem(o)) continue
            FoldDiyItems.rotatedBounds(FoldDiyItems.rectOf(cl, o, t), o.rotation, b)
            for (v in sel) {
                FoldDiyItems.rotatedBounds(FoldDiyItems.rectOf(cl, v, t), v.rotation, a)
                if (RectF.intersects(a, b)) return true
            }
        }
        return false
    }

    /**
     * Layer up / down: one step past the next overlapping item above (below) it, or all the way
     * to the top (bottom) with [toEnd] (long press).
     */
    @JvmStatic
    fun layer(launcher: Launcher, up: Boolean, toEnd: Boolean) {
        val cl = FoldDiySelection.page() ?: return
        val sel = FoldDiySelection.views().toSet()
        if (sel.isEmpty()) return
        val c = cl.shortcutsAndWidgets
        val order = ArrayList<View>()
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i)
            if (v.visibility == View.VISIBLE && FoldDiyItems.isDesktopItem(v)) order += v
        }
        val t = RectF()
        fun bounds(v: View) = FoldDiyItems.rotatedBounds(FoldDiyItems.rectOf(cl, v, t), v.rotation, RectF())
        val moving = order.filter { it in sel }
        val rest = order.filter { it !in sel }.toMutableList()
        if (toEnd) {
            order.clear()
            if (up) { order += rest; order += moving } else { order += moving; order += rest }
        } else {
            // The moving block's place among the others: past the next one that overlaps it.
            val firstIdx = order.indexOf(moving.first())
            val lastIdx = order.indexOf(moving.last())
            val selBounds = moving.map { bounds(it) }
            fun overlaps(o: View): Boolean { val b = bounds(o); return selBounds.any { RectF.intersects(it, b) } }
            var insertAfter: View? = null
            if (up) {
                for (i in lastIdx + 1 until order.size) if (order[i] !in sel && overlaps(order[i])) { insertAfter = order[i]; break }
                if (insertAfter == null) return
                val pos = rest.indexOf(insertAfter) + 1
                order.clear(); order += rest.subList(0, pos); order += moving; order += rest.subList(pos, rest.size)
            } else {
                var below: View? = null
                for (i in firstIdx - 1 downTo 0) if (order[i] !in sel && overlaps(order[i])) { below = order[i]; break }
                if (below == null) return
                val pos = rest.indexOf(below)
                order.clear(); order += rest.subList(0, pos); order += moving; order += rest.subList(pos, rest.size)
            }
        }
        val before = ArrayList<FoldDiyItems.State>()
        val changes = ArrayList<Pair<View, FoldDiyItems.State>>()
        order.forEachIndexed { i, v ->
            val s = FoldDiyItems.capture(v) ?: return@forEachIndexed
            val z = i + 1
            if (s.style.z != z) {
                before += s
                changes += v to s.copy(style = s.style.copy(z = z))
            }
        }
        if (changes.isEmpty()) return
        // Styles first, then the views' order (foldApplyZ reads every item's z).
        for ((v, s) in changes) FoldItemStyles.set(launcher, s.id, s.style)
        for (v in order) cl.foldApplyZ(v)
        for ((v, s) in changes) FoldDiyItems.apply(launcher, v, s, persist = true)
        FoldDiyUndo.recordChanged(launcher, before)
        FoldDiySelection.redraw()
        FoldDiyMode.onSelectionMoved()
    }

    // ---- Toolbar: arrange ----

    /** Align left/centre/right/top/middle/bottom: to each other, or to the canvas for one unit. */
    @JvmStatic
    fun align(launcher: Launcher, kind: Int) {
        val (cl, list) = selection() ?: return
        if (locked(list)) {
            FoldDiyTouch.flashInvalid()
            return
        }
        val us = units(cl, list)
        val ref = if (us.size == 1) FoldFreeCanvas.frame(launcher, cl).bounds else FoldDiySelection.bounds(cl, list.map { it.first })
        val deltas = us.map { u ->
            val b = u.bounds
            val d = when (kind) {
                ALIGN_LEFT -> ref.left - b.left to 0f
                ALIGN_CENTER_H -> ref.centerX() - b.centerX() to 0f
                ALIGN_RIGHT -> ref.right - b.right to 0f
                ALIGN_TOP -> 0f to ref.top - b.top
                ALIGN_CENTER_V -> 0f to ref.centerY() - b.centerY()
                else -> 0f to ref.bottom - b.bottom
            }
            u to d
        }
        moveUnits(launcher, cl, deltas)
    }

    /** Align to a canvas region (0..8, row-major; 4 = centre): the selection moves as one block. */
    @JvmStatic
    fun alignToCanvas(launcher: Launcher, region: Int) {
        val (cl, list) = selection() ?: return
        if (locked(list)) {
            FoldDiyTouch.flashInvalid()
            return
        }
        val f = FoldFreeCanvas.frame(launcher, cl).bounds
        val b = FoldDiySelection.bounds(cl, list.map { it.first })
        val col = region % 3
        val row = region / 3
        val dx = when (col) { 0 -> f.left - b.left; 1 -> f.centerX() - b.centerX(); else -> f.right - b.right }
        val dy = when (row) { 0 -> f.top - b.top; 1 -> f.centerY() - b.centerY(); else -> f.bottom - b.bottom }
        moveUnits(launcher, cl, listOf(Block(list, b) to (dx to dy)))
    }

    /** Distribute: equal gaps between the units, the first and last staying put (3 or more). */
    @JvmStatic
    fun distribute(launcher: Launcher, horizontal: Boolean) {
        val (cl, list) = selection() ?: return
        if (locked(list)) {
            FoldDiyTouch.flashInvalid()
            return
        }
        val us = units(cl, list).sortedBy { if (horizontal) it.bounds.centerX() else it.bounds.centerY() }
        if (us.size < 3) return
        val start = if (horizontal) us.first().bounds.left else us.first().bounds.top
        val end = if (horizontal) us.last().bounds.right else us.last().bounds.bottom
        val total = us.sumOf { (if (horizontal) it.bounds.width() else it.bounds.height()).toDouble() }.toFloat()
        val gap = (end - start - total) / (us.size - 1)
        var pos = start
        val deltas = us.map { u ->
            val d = if (horizontal) (pos - u.bounds.left) to 0f else 0f to (pos - u.bounds.top)
            pos += (if (horizontal) u.bounds.width() else u.bounds.height()) + gap
            u to d
        }
        moveUnits(launcher, cl, deltas)
    }

    /** Tidy into a grid: rows and columns of equal cells from the selection's top-left. */
    @JvmStatic
    fun tidy(launcher: Launcher) {
        val (cl, list) = selection() ?: return
        if (locked(list)) {
            FoldDiyTouch.flashInvalid()
            return
        }
        val us = units(cl, list)
        if (us.size < 2) return
        val sorted = us.sortedWith(compareBy({ (it.bounds.centerY() / max(1f, cl.foldPitchY * 6)).toInt() }, { it.bounds.centerX() }))
        val cols = ceil(sqrt(us.size.toDouble())).toInt().coerceAtLeast(1)
        val cw = us.maxOf { it.bounds.width() }
        val ch = us.maxOf { it.bounds.height() }
        val gap = com.android.launcher3.Utilities.dpToPx(8f).toFloat()
        val origin = FoldDiySelection.bounds(cl, list.map { it.first })
        val deltas = sorted.mapIndexed { i, u ->
            val c = i % cols
            val r = i / cols
            val cx = origin.left + c * (cw + gap) + cw / 2f
            val cy = origin.top + r * (ch + gap) + ch / 2f
            u to ((cx - u.bounds.centerX()) to (cy - u.bounds.centerY()))
        }
        moveUnits(launcher, cl, deltas)
    }

    /** Reset size: apps and folders back to one cell at 100 %, widgets unscaled, about the centre. */
    @JvmStatic
    fun resetSize(launcher: Launcher) {
        val (cl, list) = selection() ?: return
        if (locked(list)) {
            FoldDiyTouch.flashInvalid()
            return
        }
        val m = FineGrid.multiplier(launcher)
        val top = minOf(cl.foldReservedRows, cl.countY - 1)
        val changes = list.map { (v, s) ->
            var sx: Int
            var sy: Int
            var style = s.style
            when {
                FoldDiyItems.isWidget(v) -> {
                    val box = FoldDiyItems.widgetBoxSpans(cl, s)
                    sx = box[0]
                    sy = box[1]
                    style = style.copy(widgetScale = 1f, widgetAspect = 0f)
                }
                FoldDiyItems.isSticker(v) -> { sx = m; sy = m }
                else -> {
                    sx = m
                    sy = m
                    style = style.copy(iconScale = 1f)
                }
            }
            sx = sx.coerceIn(1, cl.countX)
            sy = sy.coerceIn(1, cl.countY - top)
            val x = (s.x + (s.spanX - sx) / 2).coerceIn(0, cl.countX - sx)
            val y = (s.y + (s.spanY - sy) / 2).coerceIn(top, cl.countY - sy)
            v to s.copy(x = x, y = y, spanX = sx, spanY = sy, style = style)
        }
        commit(launcher, list.map { it.second }, changes)
    }

    @JvmStatic
    fun resetRotation(launcher: Launcher) {
        val (_, list) = selection() ?: return
        if (locked(list)) {
            FoldDiyTouch.flashInvalid()
            return
        }
        commit(launcher, list.map { it.second }, list.map { (v, s) -> v to s.copy(style = s.style.copy(rotation = 0f)) })
    }

    /** Selects every item on the page (toolbar long press on the selection count). */
    @JvmStatic
    fun selectAll(cl: CellLayout) {
        val c = cl.shortcutsAndWidgets
        val ids = ArrayList<Int>()
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i)
            if (v.visibility == View.VISIBLE && FoldDiyItems.isDesktopItem(v)) ids += (v.tag as ItemInfo).id
        }
        FoldDiySelection.setIds(cl, ids)
    }
}
