package app.lawnchair.diy

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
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
        if (ids.size != before) changed(cl, cl) else redraw()
    }

    private fun changed(old: CellLayout?, new: CellLayout?) {
        old?.invalidate()
        if (new !== old) new?.invalidate()
        FoldDiyMode.invalidateOverlay()
        onChanged?.invoke()
    }

    /** Redraws the selection's page (after a live change). */
    @JvmStatic
    fun redraw() {
        page()?.invalidate()
        FoldDiyMode.invalidateOverlay()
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

    // ---- Drawing (FoldDiyOverlay, a view in the drag layer above the workspace) ----

    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val handleShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val reservedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val tmpPt = FloatArray(2)
    private val tmpR = android.graphics.Rect()

    /** Maps page point ([x], [y]) of [cl] into [overlay]'s coordinates. */
    private fun map(launcher: Launcher, overlay: View, cl: CellLayout, x: Float, y: Float): PointF {
        tmpPt[0] = x
        tmpPt[1] = y
        launcher.dragLayer.getDescendantCoordRelativeToSelf(cl, tmpPt)
        return PointF(tmpPt[0] - overlay.left, tmpPt[1] - overlay.top)
    }

    /** The outline of footprint [r] turned by [rot] on [cl], as a closed path in overlay space. */
    private fun outline(launcher: Launcher, overlay: View, cl: CellLayout, r: RectF, rot: Float): Path {
        path.reset()
        val pts = arrayOf(r.left to r.top, r.right to r.top, r.right to r.bottom, r.left to r.bottom)
        pts.forEachIndexed { i, (x, y) ->
            val q = FoldDiyItems.rotatePoint(x, y, r.centerX(), r.centerY(), rot)
            val m = map(launcher, overlay, cl, q.x, q.y)
            if (i == 0) path.moveTo(m.x, m.y) else path.lineTo(m.x, m.y)
        }
        path.close()
        return path
    }

    /**
     * Draws DIY Home's outlines over every visible free-canvas page: the Glance rows (faint
     * dashed), every item (faint dashed), the selection (solid white with a dark shadow, red at a
     * limit), the multi-selection bounds (dashed) and the handles. Rotated items are outlined
     * rotated. Called from [FoldDiyOverlay.onDraw]; it sits above the workspace in the drag
     * layer, so widgets and hardware layers can't cover it.
     */
    @JvmStatic
    fun drawOverlay(launcher: Launcher, overlay: View, canvas: Canvas) {
        if (!FoldDiyMode.isActive(launcher)) return
        val ws = launcher.workspace ?: return
        val dl = launcher.dragLayer
        val d = overlay.resources.displayMetrics.density
        val corner = android.graphics.CornerPathEffect(6f * d)
        dashPaint.strokeWidth = 1.2f * d
        dashPaint.color = 0x99FFFFFF.toInt()
        dashPaint.pathEffect = android.graphics.ComposePathEffect(DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f), corner)
        shadowPaint.strokeWidth = 4f * d
        shadowPaint.color = 0x59000000
        shadowPaint.pathEffect = corner
        solidPaint.strokeWidth = 2f * d
        solidPaint.pathEffect = corner
        reservedPaint.strokeWidth = 1f * d
        reservedPaint.color = 0x4DFFFFFF
        reservedPaint.pathEffect = android.graphics.ComposePathEffect(DashPathEffect(floatArrayOf(3f * d, 5f * d), 0f), android.graphics.CornerPathEffect(12f * d))
        val r = RectF()
        for (i in 0 until ws.childCount) {
            val cl = ws.getChildAt(i) as? CellLayout ?: continue
            if (!cl.isShown || !cl.isFoldFreeCanvas) continue
            dl.getDescendantRectRelativeToSelf(cl, tmpR)
            if (tmpR.right <= 0 || tmpR.left >= dl.width) continue
            val selected = if (cl === page()) ids else emptySet()
            val selColor = if (invalid && cl === page()) 0xFFFF4B4B.toInt() else Color.WHITE
            // The Glance rows: nothing can be placed there
            val reserved = cl.foldReservedRows.coerceAtMost(cl.countY - 1)
            if (reserved > 0) {
                cl.cellToRect(0, 0, cl.countX, reserved, tmpR)
                r.set(tmpR)
                canvas.drawPath(outline(launcher, overlay, cl, r, 0f), reservedPaint)
            }
            val c = cl.shortcutsAndWidgets
            for (j in 0 until c.childCount) {
                val v = c.getChildAt(j)
                if (v.visibility != View.VISIBLE || !FoldDiyItems.isDesktopItem(v)) continue
                val info = v.tag as com.android.launcher3.model.data.ItemInfo
                FoldDiyItems.rectOf(cl, v, r)
                val p = outline(launcher, overlay, cl, r, v.rotation)
                if (info.id in selected) {
                    canvas.drawPath(p, shadowPaint)
                    solidPaint.color = selColor
                    canvas.drawPath(p, solidPaint)
                } else {
                    dashPaint.color = 0x40000000
                    dashPaint.strokeWidth = 2.6f * d
                    canvas.drawPath(p, dashPaint)
                    dashPaint.color = 0x99FFFFFF.toInt()
                    dashPaint.strokeWidth = 1.2f * d
                    canvas.drawPath(p, dashPaint)
                }
                if (FoldItemStyles.get(info.id)?.locked == true) {
                    val q = FoldDiyItems.rotatePoint(r.right, r.top, r.centerX(), r.centerY(), v.rotation)
                    val m = map(launcher, overlay, cl, q.x, q.y)
                    drawLock(canvas, m.x, m.y, d)
                }
            }
            if (cl === page()) drawHandles(launcher, overlay, cl, canvas, d, selColor)
        }
    }

    private fun drawHandles(launcher: Launcher, overlay: View, cl: CellLayout, canvas: Canvas, d: Float, color: Int) {
        val vs = views()
        val box = box() ?: return
        if (vs.size > 1) {
            // The dashed bounds of the whole selection
            val b = RectF(box.cx - box.w / 2, box.cy - box.h / 2, box.cx + box.w / 2, box.cy + box.h / 2)
            val p = outline(launcher, overlay, cl, b, 0f)
            solidPaint.pathEffect = DashPathEffect(floatArrayOf(8f * d, 5f * d), 0f)
            solidPaint.strokeWidth = 1.5f * d
            solidPaint.color = 0x59000000
            shadowPaint.pathEffect = solidPaint.pathEffect
            canvas.drawPath(p, shadowPaint)
            solidPaint.color = color
            canvas.drawPath(p, solidPaint)
            solidPaint.strokeWidth = 2f * d
        }
        solidPaint.pathEffect = null
        shadowPaint.pathEffect = null
        if (vs.any { FoldItemStyles.get((it.tag as com.android.launcher3.model.data.ItemInfo).id)?.locked == true }) return
        fun m(p: PointF) = map(launcher, overlay, cl, p.x, p.y)
        handleFill.color = Color.WHITE
        handleShadow.color = 0x40000000
        val ring = if (color == Color.WHITE) 0xFF5F6368.toInt() else color
        val hr = 6f * d
        // Rotate handle on a stem above the top edge
        val top = m(box.edge(HANDLE_TOP))
        val rh = m(box.rotateHandle(rotateOffset))
        shadowPaint.strokeWidth = 3.5f * d
        canvas.drawLine(top.x, top.y, rh.x, rh.y, shadowPaint)
        solidPaint.color = color
        solidPaint.strokeWidth = 1.5f * d
        canvas.drawLine(top.x, top.y, rh.x, rh.y, solidPaint)
        fun handle(p: PointF, radius: Float) {
            canvas.drawCircle(p.x, p.y + 0.8f * d, radius + 1.2f * d, handleShadow)
            canvas.drawCircle(p.x, p.y, radius, handleFill)
            solidPaint.color = ring
            solidPaint.strokeWidth = 1.2f * d
            canvas.drawCircle(p.x, p.y, radius, solidPaint)
        }
        handle(rh, hr * 1.25f)
        val arc = RectF(rh.x - hr * 0.65f, rh.y - hr * 0.65f, rh.x + hr * 0.65f, rh.y + hr * 0.65f)
        canvas.drawArc(arc, -60f, 280f, false, solidPaint)
        for (i in HANDLE_TL..HANDLE_BR) handle(m(box.corner(i)), hr)
        val touch = Utilities.dpToPx(22f).toFloat()
        if (hasEdges(vs) && box.w > touch * 2.5f && box.h > touch * 2.5f) {
            for (i in HANDLE_LEFT..HANDLE_BOTTOM) handle(m(box.edge(i)), hr * 0.75f)
        }
        solidPaint.strokeWidth = 2f * d
        solidPaint.color = color
    }

    /** A small padlock badge at a locked item's top-right corner. */
    private fun drawLock(canvas: Canvas, x: Float, y: Float, d: Float) {
        val r = 9f * d
        badgePaint.style = Paint.Style.FILL
        badgePaint.color = 0x40000000
        canvas.drawCircle(x, y + 0.8f * d, r + 1f * d, badgePaint)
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

/**
 * Fold Launcher: DIY Home's outline layer - a full-size, touch-transparent view in the drag layer,
 * above the workspace and below the DIY toolbar and joystick. It redraws when the selection or
 * an item changes ([FoldDiySelection.redraw]) and whenever the workspace scrolls or lays out.
 */
@android.annotation.SuppressLint("ViewConstructor")
class FoldDiyOverlay(private val launcher: Launcher) : View(launcher) {

    private val scrollListener = android.view.ViewTreeObserver.OnScrollChangedListener { invalidate() }

    // Where the pages were when the outlines were last drawn. Checked before every frame, so the
    // outlines of every page on screen (the one leaving and the one coming in) follow a swipe
    // frame by frame instead of catching up once the page has settled.
    private var drawnState = 0L
    private val preDrawListener = android.view.ViewTreeObserver.OnPreDrawListener {
        if (FoldDiyMode.isActive(launcher) && pageState() != drawnState) invalidate()
        true
    }

    /** A cheap fingerprint of the workspace scroll and every page's position, scale and translation. */
    private fun pageState(): Long {
        val ws = launcher.workspace ?: return 0L
        var h = 17L
        fun mixF(v: Float) { h = h * 31 + java.lang.Float.floatToIntBits(v) }
        fun mixI(v: Int) { h = h * 31 + v }
        mixI(ws.scrollX); mixI(ws.scrollY)
        mixF(ws.translationX); mixF(ws.translationY); mixF(ws.scaleX); mixF(ws.alpha)
        for (i in 0 until ws.childCount) {
            val cl = ws.getChildAt(i)
            mixI(cl.left); mixI(cl.top); mixI(cl.visibility)
            mixF(cl.translationX); mixF(cl.translationY); mixF(cl.scaleX); mixF(cl.scaleY)
            mixF(cl.rotationY); mixF(cl.alpha)
        }
        return h
    }
    private val layoutListener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        // Follow the drag layer's size (cover / inner screen, rotation)
        val p = parent as? View
        val lp = layoutParams as? com.android.launcher3.views.BaseDragLayer.LayoutParams
        if (p != null && lp != null && p.width > 0 && (lp.width != p.width || lp.height != p.height)) {
            lp.width = p.width
            lp.height = p.height
            requestLayout()
        }
        invalidate()
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    override fun onTouchEvent(event: android.view.MotionEvent?): Boolean = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnScrollChangedListener(scrollListener)
        viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        viewTreeObserver.addOnPreDrawListener(preDrawListener)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnScrollChangedListener(scrollListener)
        viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
        viewTreeObserver.removeOnPreDrawListener(preDrawListener)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        drawnState = pageState()
        try {
            FoldDiySelection.drawOverlay(launcher, this, canvas)
        } catch (e: RuntimeException) {
            // Never take the home screen down over an outline
            android.util.Log.e("FoldDiy", "Couldn't draw the DIY outlines", e)
        }
        // Keep up with page swipes and animations (settle, snap) while DIY Home is on
        val ws = launcher.workspace
        if (ws != null && (ws.isPageInTransition || !ws.isFinishedSwitchingState)) postInvalidateOnAnimation()
    }
}
