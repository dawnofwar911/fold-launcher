package app.lawnchair.diy

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.View
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.Utilities
import java.lang.ref.WeakReference
import kotlin.math.hypot

/**
 * Fold Launcher: DIY Home's selection, like Good Lock's Home Up editor.
 *
 * - Every desktop item on a free-canvas page shows a dashed outline while DIY mode is on.
 * - Selected items show a solid white outline; the selection (one item, or the bounds of several)
 *   has four corner handles to scale it and a rotate handle above it. A single widget, stack or
 *   sticker also gets edge handles that resize it without scaling its contents.
 * - An operation that can't be done (too big, too small, out of the page) turns it red.
 * - Locked items show a padlock badge.
 *
 * Items are kept by id (stickers have negative ids); grouped items ([FoldItemStyles.Style.groupId])
 * are always selected together. The selection lives on one page at a time.
 */
object FoldDiySelection {

    const val HANDLE_NONE = -1
    const val HANDLE_TL = 0
    const val HANDLE_TR = 1
    const val HANDLE_BL = 2
    const val HANDLE_BR = 3
    const val HANDLE_ROTATE = 4
    const val HANDLE_LEFT = 5
    const val HANDLE_TOP = 6
    const val HANDLE_RIGHT = 7
    const val HANDLE_BOTTOM = 8

    private val ids = LinkedHashSet<Int>()
    private var pageRef: WeakReference<CellLayout>? = null

    /** The current operation can't be done (red outline). */
    @JvmField
    var invalid = false

    /** Called when the selection changes (the joystick and toolbar update). */
    @JvmField
    var onChanged: (() -> Unit)? = null

    val isEmpty get() = ids.isEmpty()
    val size get() = ids.size

    fun ids(): Set<Int> = ids

    fun page(): CellLayout? = pageRef?.get()

    /** The selected items' views (visible ones on the selection's page), in drawing order. */
    @JvmStatic
    fun views(): List<View> {
        val cl = page() ?: return emptyList()
        val c = cl.shortcutsAndWidgets
        val out = ArrayList<View>()
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i)
            val info = v.tag as? com.android.launcher3.model.data.ItemInfo ?: continue
            if (v.visibility == View.VISIBLE && info.id in ids) out += v
        }
        return out
    }

    @JvmStatic
    fun contains(view: View): Boolean {
        val info = view.tag as? com.android.launcher3.model.data.ItemInfo ?: return false
        return info.id in ids && FoldDiyItems.pageOf(view) === page()
    }

    /** [view]'s id and every item grouped with it. */
    @JvmStatic
    fun withGroup(view: View): Set<Int> {
        val info = view.tag as? com.android.launcher3.model.data.ItemInfo ?: return emptySet()
        val g = FoldItemStyles.get(info.id)?.groupId ?: 0
        val out = LinkedHashSet<Int>()
        out += info.id
        if (g != 0) out += FoldItemStyles.groupMembers(g)
        return out
    }

    /** Selects only [view] (and its group). */
    @JvmStatic
    fun selectOnly(view: View) {
        val cl = FoldDiyItems.pageOf(view) ?: return
        val old = page()
        ids.clear()
        ids += withGroup(view)
        pageRef = WeakReference(cl)
        changed(old, cl)
    }

    /** Tap in DIY mode: adds [view] (and its group) to the selection, or takes it out. */
    @JvmStatic
    fun toggle(view: View) {
        val cl = FoldDiyItems.pageOf(view) ?: return
        val old = page()
        if (old !== cl) {
            ids.clear()
            pageRef = WeakReference(cl)
        }
        val group = withGroup(view)
        if (contains(view)) ids.removeAll(group) else ids.addAll(group)
        changed(old, cl)
    }

    @JvmStatic
    fun setIds(cl: CellLayout, newIds: Collection<Int>) {
        val old = page()
        ids.clear()
        ids.addAll(newIds)
        pageRef = WeakReference(cl)
        changed(old, cl)
    }

    @JvmStatic
    fun clear() {
        val old = page()
        if (ids.isEmpty() && !invalid) return
        ids.clear()
        invalid = false
        changed(old, null)
    }

    /** Drops ids whose item has gone or is hidden. */
    @JvmStatic
    fun prune(launcher: Launcher) {
        val cl = page()
        val before = ids.size
        ids.removeAll { id ->
            val v = FoldDiyItems.viewFor(launcher, id)
            v == null || v.visibility != View.VISIBLE || FoldDiyItems.pageOf(v) !== cl
        }
        if (ids.size != before) changed(cl, cl) else cl?.invalidate()
    }

    private fun changed(old: CellLayout?, new: CellLayout?) {
        old?.invalidate()
        if (new !== old) new?.invalidate()
        onChanged?.invoke()
    }

    /** Redraws the selection's page (after a live change). */
    @JvmStatic
    fun redraw() {
        page()?.invalidate()
    }

    // ---- Geometry ----

    /** The selection's box on its page: centre, size and rotation (degrees). */
    class Box(val cx: Float, val cy: Float, val w: Float, val h: Float, val rotation: Float) {
        fun corner(i: Int): PointF {
            val x = if (i == HANDLE_TL || i == HANDLE_BL) cx - w / 2 else cx + w / 2
            val y = if (i == HANDLE_TL || i == HANDLE_TR) cy - h / 2 else cy + h / 2
            return FoldDiyItems.rotatePoint(x, y, cx, cy, rotation)
        }

        fun edge(i: Int): PointF {
            val (x, y) = when (i) {
                HANDLE_LEFT -> cx - w / 2 to cy
                HANDLE_RIGHT -> cx + w / 2 to cy
                HANDLE_TOP -> cx to cy - h / 2
                else -> cx to cy + h / 2
            }
            return FoldDiyItems.rotatePoint(x, y, cx, cy, rotation)
        }

        fun rotateHandle(offset: Float): PointF =
            FoldDiyItems.rotatePoint(cx, cy - h / 2 - offset, cx, cy, rotation)
    }

    private val rotateOffset get() = Utilities.dpToPx(30f).toFloat()

    /** The box around the selection (one item: its rotated footprint; several: their bounds). */
    @JvmStatic
    fun box(): Box? {
        val cl = page() ?: return null
        val vs = views()
        if (vs.isEmpty()) return null
        if (vs.size == 1) {
            val r = FoldDiyItems.rectOf(cl, vs[0], RectF())
            return Box(r.centerX(), r.centerY(), r.width(), r.height(), vs[0].rotation)
        }
        val u = bounds(cl, vs)
        return Box(u.centerX(), u.centerY(), u.width(), u.height(), 0f)
    }

    /** The axis-aligned bounds of [views] (rotation included) on [cl]. */
    @JvmStatic
    fun bounds(cl: CellLayout, views: List<View>): RectF {
        val u = RectF()
        val r = RectF()
        val b = RectF()
        var first = true
        for (v in views) {
            FoldDiyItems.rectOf(cl, v, r)
            FoldDiyItems.rotatedBounds(r, v.rotation, b)
            if (first) u.set(b) else u.union(b)
            first = false
        }
        return u
    }

    /** Whether the selection has edge handles (one widget, stack or sticker). */
    private fun hasEdges(vs: List<View>): Boolean =
        vs.size == 1 && (FoldDiyItems.isWidget(vs[0]) || FoldDiyItems.isSticker(vs[0]))

    /** The handle at page point ([px], [py]), or [HANDLE_NONE]. */
    @JvmStatic
    fun handleAt(cl: CellLayout, px: Float, py: Float): Int {
        if (cl !== page()) return HANDLE_NONE
        val box = box() ?: return HANDLE_NONE
        val touch = Utilities.dpToPx(22f).toFloat()
        var best = HANDLE_NONE
        var bestD = touch
        fun offer(h: Int, p: PointF) {
            val d = hypot(p.x - px, p.y - py)
            if (d < bestD) {
                bestD = d
                best = h
            }
        }
        offer(HANDLE_ROTATE, box.rotateHandle(rotateOffset))
        for (i in HANDLE_TL..HANDLE_BR) offer(i, box.corner(i))
        if (hasEdges(views()) && box.w > touch * 2.5f && box.h > touch * 2.5f) {
            for (i in HANDLE_LEFT..HANDLE_BOTTOM) offer(i, box.edge(i))
        }
        return best
    }

    // ---- Drawing (CellLayout.dispatchDraw, DIY mode on a free-canvas page) ----

    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val reservedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    @JvmStatic
    fun draw(cl: CellLayout, canvas: Canvas) {
        val launcher = cl.context as? Launcher ?: return
        if (!FoldDiyMode.isActive(launcher) || !cl.isFoldFreeCanvas) return
        val d = cl.resources.displayMetrics.density
        dashPaint.strokeWidth = 1.2f * d
        dashPaint.color = 0xCCFFFFFF.toInt()
        dashPaint.pathEffect = DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f)
        shadowPaint.strokeWidth = 2.6f * d
        shadowPaint.color = 0x40000000
        shadowPaint.pathEffect = dashPaint.pathEffect
        val selColor = if (invalid && cl === page()) 0xFFFF4B4B.toInt() else Color.WHITE
        solidPaint.strokeWidth = 2f * d
        solidPaint.color = selColor
        solidPaint.pathEffect = null

        val c = cl.shortcutsAndWidgets
        val r = RectF()
        val corner = 6f * d
        // The Glance rows: nothing can be placed there (faint dashed outline)
        val reserved = cl.foldReservedRows.coerceAtMost(cl.countY - 1)
        if (reserved > 0) {
            val t = android.graphics.Rect()
            cl.cellToRect(0, 0, cl.countX, reserved, t)
            r.set(t)
            reservedPaint.strokeWidth = 1f * d
            reservedPaint.color = 0x59FFFFFF
            reservedPaint.pathEffect = DashPathEffect(floatArrayOf(3f * d, 5f * d), 0f)
            canvas.drawRoundRect(r, 12f * d, 12f * d, reservedPaint)
        }
        val selected = if (cl === page()) ids else emptySet()
        canvas.save()
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i)
            if (v.visibility != View.VISIBLE || !FoldDiyItems.isDesktopItem(v)) continue
            val info = v.tag as com.android.launcher3.model.data.ItemInfo
            FoldDiyItems.rectOf(cl, v, r)
            canvas.save()
            canvas.rotate(v.rotation, r.centerX(), r.centerY())
            if (info.id in selected) {
                shadowPaint.pathEffect = null
                canvas.drawRoundRect(r, corner, corner, shadowPaint)
                canvas.drawRoundRect(r, corner, corner, solidPaint)
                shadowPaint.pathEffect = dashPaint.pathEffect
            } else {
                canvas.drawRoundRect(r, corner, corner, shadowPaint)
                canvas.drawRoundRect(r, corner, corner, dashPaint)
            }
            if (FoldItemStyles.get(info.id)?.locked == true) drawLock(canvas, r.right, r.top, d)
            canvas.restore()
        }
        if (cl === page()) drawHandles(cl, canvas, d, selColor)
        canvas.restore()
    }

    private fun drawHandles(cl: CellLayout, canvas: Canvas, d: Float, color: Int) {
        val vs = views()
        val box = box() ?: return
        if (vs.size > 1) {
            // The bounds of the whole selection
            canvas.save()
            solidPaint.pathEffect = DashPathEffect(floatArrayOf(8f * d, 4f * d), 0f)
            solidPaint.strokeWidth = 1.2f * d
            canvas.drawRect(box.cx - box.w / 2, box.cy - box.h / 2, box.cx + box.w / 2, box.cy + box.h / 2, solidPaint)
            solidPaint.pathEffect = null
            solidPaint.strokeWidth = 2f * d
            canvas.restore()
        }
        if (vs.any { FoldItemStyles.get((it.tag as com.android.launcher3.model.data.ItemInfo).id)?.locked == true }) return
        handleFill.color = Color.WHITE
        shadowPaint.pathEffect = null
        solidPaint.color = if (color == Color.WHITE) 0xFF5F6368.toInt() else color
        solidPaint.strokeWidth = 1.2f * d
        val hr = 6f * d
        // Rotate handle on a stem above the top edge
        val top = box.edge(HANDLE_TOP)
        val rh = box.rotateHandle(rotateOffset)
        solidPaint.color = color
        solidPaint.strokeWidth = 1.5f * d
        canvas.drawLine(top.x, top.y, rh.x, rh.y, solidPaint)
        solidPaint.color = if (color == Color.WHITE) 0xFF5F6368.toInt() else color
        solidPaint.strokeWidth = 1.2f * d
        canvas.drawCircle(rh.x, rh.y, hr * 1.25f, handleFill)
        canvas.drawCircle(rh.x, rh.y, hr * 1.25f, solidPaint)
        // a small turning arrow inside
        val arc = RectF(rh.x - hr * 0.65f, rh.y - hr * 0.65f, rh.x + hr * 0.65f, rh.y + hr * 0.65f)
        canvas.drawArc(arc, -60f, 280f, false, solidPaint)
        for (i in HANDLE_TL..HANDLE_BR) {
            val p = box.corner(i)
            canvas.drawCircle(p.x, p.y, hr, handleFill)
            canvas.drawCircle(p.x, p.y, hr, solidPaint)
        }
        val touch = Utilities.dpToPx(22f).toFloat()
        if (hasEdges(vs) && box.w > touch * 2.5f && box.h > touch * 2.5f) {
            for (i in HANDLE_LEFT..HANDLE_BOTTOM) {
                val p = box.edge(i)
                canvas.save()
                canvas.rotate(box.rotation, p.x, p.y)
                val horizontal = i == HANDLE_TOP || i == HANDLE_BOTTOM
                val hw = if (horizontal) hr * 1.6f else hr * 0.6f
                val hh = if (horizontal) hr * 0.6f else hr * 1.6f
                val rr = RectF(p.x - hw, p.y - hh, p.x + hw, p.y + hh)
                canvas.drawRoundRect(rr, hr, hr, handleFill)
                canvas.drawRoundRect(rr, hr, hr, solidPaint)
                canvas.restore()
            }
        }
        solidPaint.strokeWidth = 2f * d
        solidPaint.color = color
    }

    /** A small padlock badge at a locked item's top-right corner. */
    private fun drawLock(canvas: Canvas, x: Float, y: Float, d: Float) {
        val r = 9f * d
        badgePaint.style = Paint.Style.FILL
        badgePaint.color = Color.WHITE
        canvas.drawCircle(x, y, r, badgePaint)
        badgePaint.color = 0xFF202124.toInt()
        val bw = 7f * d
        val bh = 5.5f * d
        canvas.drawRoundRect(x - bw / 2, y - bh / 2 + 1.5f * d, x + bw / 2, y + bh / 2 + 1.5f * d, 1.2f * d, 1.2f * d, badgePaint)
        badgePaint.style = Paint.Style.STROKE
        badgePaint.strokeWidth = 1.4f * d
        canvas.drawArc(x - 2.4f * d, y - 4.6f * d, x + 2.4f * d, y + 0.6f * d, 180f, 180f, false, badgePaint)
    }
}
