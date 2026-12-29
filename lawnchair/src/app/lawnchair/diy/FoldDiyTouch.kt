package app.lawnchair.diy

import android.graphics.PointF
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.dragndrop.DragLayer
import com.android.launcher3.model.data.ItemInfo
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Fold Launcher: DIY Home's touch handling on the desktop, called first from
 * [DragLayer.dispatchTouchEvent] (through [FoldDiyGestures]) while DIY mode is on.
 *
 * In DIY mode nothing on a free-canvas page launches: a touch that starts on an item (app,
 * folder, widget, stack, sticker) or on a selection handle is taken here before any child sees
 * it, which is also what stops widgets and stacks from opening their app.
 *
 * - Tap an item: add it (and its group) to the selection, or take it out. Tap empty space:
 *   clear the selection (the touch still reaches the workspace, so pages swipe as usual).
 * - Drag an item: moves the selection (a drag on an unselected item selects only it first).
 *   Snaps to alignment guides; items stay inside the page (red outline at the edge). Held at the
 *   left or right edge for a moment, a single item moves to the next page.
 * - Corner handles scale the selection about the opposite corner; the rotate handle turns it;
 *   edge handles (one widget, stack or sticker) resize it without scaling its contents.
 * - Two fingers on the selection (or anywhere while something is selected): pinch to scale and
 *   turn. Rotation clicks to 0/45/90... within 4 degrees.
 *
 * Every gesture is one Undo step.
 */
object FoldDiyTouch {

    private const val MODE_IDLE = 0
    private const val MODE_PASS = 1 // touch goes to the launcher as usual
    private const val MODE_EMPTY = 2 // empty space: passed through, a tap clears the selection
    private const val MODE_PENDING = 3 // finger down on an item
    private const val MODE_MOVE = 4
    private const val MODE_HANDLE = 5
    private const val MODE_PINCH = 6
    private const val MODE_BLOCKED = 7 // consumed, nothing happens (locked item)

    private const val ROTATION_SNAP = 4f
    private const val EDGE_DWELL_MS = 650L
    private const val TAP_MS = 350L

    private var mode = MODE_IDLE
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var page: CellLayout? = null
    private var pendingView: View? = null
    private var handle = FoldDiySelection.HANDLE_NONE

    // Gesture state
    private val befores = LinkedHashMap<Int, FoldDiyItems.State>()
    private var starts: List<Pair<View, FoldDiyItems.State>> = emptyList()
    private val union0 = RectF()
    private var others: List<RectF> = emptyList()
    private val guides = FoldSnap.Guides()
    private var lastSig = 0L
    private var pageScale = 1f
    private var box0: FoldDiySelection.Box? = null
    private var pinchSpan0 = 0f
    private var pinchAngle0 = 0f
    private val anchor = PointF()
    private var lastRotSnap = Float.NaN
    private var edgeSide = 0
    private var edgeSince = 0L

    private fun slop(v: View) = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat()

    /** Returns [FoldDiyGestures.PASS], [FoldDiyGestures.CONSUME] or CONSUME_AND_CANCEL. */
    @JvmStatic
    fun onTouch(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) return onDown(launcher, dragLayer, ev)
        val result = when (mode) {
            MODE_PENDING -> onPending(launcher, dragLayer, ev)
            MODE_MOVE -> onMove(launcher, dragLayer, ev)
            MODE_HANDLE -> onHandle(launcher, dragLayer, ev)
            MODE_PINCH -> onPinch(launcher, dragLayer, ev)
            MODE_BLOCKED -> FoldDiyGestures.CONSUME
            MODE_EMPTY -> onEmpty(launcher, dragLayer, ev)
            else -> FoldDiyGestures.PASS
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            mode = MODE_IDLE
            pendingView = null
        }
        return result
    }

    private fun onDown(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        mode = MODE_PASS
        befores.clear()
        downX = ev.x
        downY = ev.y
        downTime = ev.eventTime
        page = null
        pendingView = null
        if (launcher.dragController.isDragging) return FoldDiyGestures.PASS
        if (FoldDiyMode.chromeHit(ev.x, ev.y)) return FoldDiyGestures.PASS
        FoldDiyMode.closePanels()
        val blocking = AbstractFloatingView.getTopOpenViewWithType(
            launcher,
            AbstractFloatingView.TYPE_ALL and AbstractFloatingView.TYPE_SNACKBAR.inv() and
                AbstractFloatingView.TYPE_DISCOVERY_BOUNCE.inv() and AbstractFloatingView.TYPE_LISTENER.inv(),
        )
        if (blocking != null) return FoldDiyGestures.PASS
        val cl = pageAt(launcher, dragLayer, ev.x, ev.y)
        if (cl == null) {
            mode = MODE_EMPTY
            return FoldDiyGestures.PASS
        }
        page = cl
        val p = toPage(dragLayer, cl, ev.x, ev.y)
        val h = FoldDiySelection.handleAt(cl, p.x, p.y)
        if (h != FoldDiySelection.HANDLE_NONE) {
            handle = h
            if (!beginTransform(launcher, cl)) {
                mode = MODE_BLOCKED
                flashInvalid()
                return FoldDiyGestures.CONSUME
            }
            box0 = FoldDiySelection.box()
            mode = MODE_HANDLE
            return FoldDiyGestures.CONSUME
        }
        val item = FoldDiyItems.itemAt(cl, p.x, p.y)
        if (item != null) {
            pendingView = item
            mode = MODE_PENDING
            return FoldDiyGestures.CONSUME
        }
        mode = MODE_EMPTY
        return FoldDiyGestures.PASS
    }

    // ---- Empty space ----

    private fun onEmpty(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        when (ev.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> if (ev.pointerCount == 2 && !FoldDiySelection.isEmpty) {
                val cl = FoldDiySelection.page() ?: return FoldDiyGestures.PASS
                if (!cl.isShown) return FoldDiyGestures.PASS
                page = cl
                if (startPinch(launcher, dragLayer, cl, ev)) return FoldDiyGestures.CONSUME_AND_CANCEL
                mode = MODE_EMPTY
            }
            MotionEvent.ACTION_UP -> {
                val moved = hypot(ev.x - downX, ev.y - downY)
                if (moved < slop(dragLayer) && ev.eventTime - downTime < TAP_MS) FoldDiySelection.clear()
            }
        }
        return FoldDiyGestures.PASS
    }

    // ---- Finger down on an item ----

    private fun onPending(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        val v = pendingView ?: return FoldDiyGestures.CONSUME
        val cl = page ?: return FoldDiyGestures.CONSUME
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (hypot(ev.x - downX, ev.y - downY) > slop(dragLayer)) {
                if (!FoldDiySelection.contains(v)) FoldDiySelection.selectOnly(v)
                if (!beginTransform(launcher, cl)) {
                    mode = MODE_BLOCKED
                    flashInvalid()
                    return FoldDiyGestures.CONSUME
                }
                mode = MODE_MOVE
                edgeSide = 0
                return onMove(launcher, dragLayer, ev)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (ev.pointerCount == 2) {
                if (!FoldDiySelection.contains(v)) FoldDiySelection.selectOnly(v)
                if (!startPinch(launcher, dragLayer, cl, ev)) {
                    mode = MODE_BLOCKED
                    flashInvalid()
                }
            }
            MotionEvent.ACTION_UP -> {
                FoldDiySelection.toggle(v)
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        return FoldDiyGestures.CONSUME
    }

    /** Captures the selection for a move/scale/rotate; false when it is locked or empty. */
    private fun beginTransform(launcher: Launcher, cl: CellLayout): Boolean {
        val vs = FoldDiySelection.views()
        if (vs.isEmpty()) return false
        if (vs.any { FoldItemStyles.get((it.tag as ItemInfo).id)?.locked == true }) return false
        starts = vs.mapNotNull { v -> FoldDiyItems.capture(v)?.let { v to it } }
        for ((_, s) in starts) befores.putIfAbsent(s.id, s)
        union0.set(FoldDiySelection.bounds(cl, vs))
        others = otherRects(cl, vs)
        pageScale = FoldFreeCanvas.scaleOf(launcher, cl)
        lastSig = 0L
        lastRotSnap = Float.NaN
        FoldDiySelection.invalid = false
        return starts.isNotEmpty()
    }

    private fun otherRects(cl: CellLayout, exclude: List<View>): List<RectF> {
        val c = cl.shortcutsAndWidgets
        val out = ArrayList<RectF>()
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i)
            if (v in exclude || v.visibility != View.VISIBLE || !FoldDiyItems.isDesktopItem(v)) continue
            val r = FoldDiyItems.rectOf(cl, v, RectF())
            out += FoldDiyItems.rotatedBounds(r, v.rotation, RectF())
        }
        return out
    }

    // ---- Move ----

    private fun onMove(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        val cl = page ?: return FoldDiyGestures.CONSUME
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = (ev.x - downX) / pageScale
                val dy = (ev.y - downY) / pageScale
                val r = RectF(union0)
                r.offset(dx, dy)
                if (FoldFreeCanvas.snapEnabled(launcher)) {
                    FoldSnap.snapMove(r, others, FoldFreeCanvas.frame(launcher, cl), FoldFreeCanvas.threshold(launcher, cl), guides)
                } else {
                    guides.clear()
                }
                cl.setFoldGuides(guides)
                lastSig = FoldFreeCanvas.tickOnNewSnap(cl, guides, lastSig)
                var cx = ((r.left - union0.left) / cl.foldPitchX).roundToInt()
                var cy = ((r.top - union0.top) / cl.foldPitchY).roundToInt()
                val minX = starts.minOf { it.second.x }
                val maxX = starts.maxOf { it.second.x + it.second.spanX }
                val minY = starts.minOf { it.second.y }
                val maxY = starts.maxOf { it.second.y + it.second.spanY }
                val top = minOf(cl.foldReservedRows, cl.countY - 1)
                val wantX = cx
                val wantY = cy
                cx = cx.coerceIn(-minX, cl.countX - maxX)
                cy = cy.coerceIn(top - minY, cl.countY - maxY)
                val clamped = cx != wantX || cy != wantY
                FoldDiySelection.invalid = clamped
                for ((v, s) in starts) {
                    FoldDiyItems.apply(launcher, v, s.copy(x = s.x + cx, y = s.y + cy), persist = false)
                }
                FoldDiySelection.redraw()
                FoldDiyMode.onSelectionMoved()
                checkEdgeDwell(launcher, dragLayer, cl, ev, wantX != cx)
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (ev.pointerCount == 2) {
                commitLive(launcher)
                startPinch(launcher, dragLayer, cl, ev)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finish(launcher)
        }
        return FoldDiyGestures.CONSUME
    }

    /**
     * Good Lock: hold a single item at the page's left or right edge and it moves to the next
     * page (it lands at the same height, just inside the near edge).
     */
    private fun checkEdgeDwell(launcher: Launcher, dragLayer: DragLayer, cl: CellLayout, ev: MotionEvent, pushing: Boolean) {
        if (starts.size != 1 || !pushing) {
            edgeSide = 0
            return
        }
        val edge = com.android.launcher3.Utilities.dpToPx(28f)
        val side = when {
            ev.x < edge -> -1
            ev.x > dragLayer.width - edge -> 1
            else -> 0
        }
        if (side == 0) {
            edgeSide = 0
            return
        }
        if (side != edgeSide) {
            edgeSide = side
            edgeSince = ev.eventTime
            return
        }
        if (ev.eventTime - edgeSince < EDGE_DWELL_MS) return
        val ws = launcher.workspace ?: return
        val index = ws.indexOfChild(cl) + side
        val target = ws.getChildAt(index) as? CellLayout ?: return
        if (!target.isFoldFreeCanvas) return
        val screenId = ws.getCellLayoutId(target)
        if (screenId < 0) return
        val (v, s) = starts[0]
        val cur = FoldDiyItems.capture(v) ?: return
        val nx = if (side > 0) 0 else target.countX - cur.spanX
        val moved = cur.copy(screenId = screenId, x = nx)
        if (!FoldDiyItems.apply(launcher, v, moved, persist = true)) return
        ws.snapToPage(index)
        FoldDiySelection.setIds(target, FoldDiySelection.ids().toList())
        // Carry on dragging on the new page from where the finger is.
        page = target
        downX = ev.x
        downY = ev.y
        starts = listOf(v to moved)
        union0.set(FoldDiySelection.bounds(target, listOf(v)))
        others = otherRects(target, listOf(v))
        befores.putIfAbsent(s.id, s)
        edgeSide = 0
        cl.setFoldGuides(null)
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    // ---- Handles ----

    private fun onHandle(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        val cl = page ?: return FoldDiyGestures.CONSUME
        val box = box0 ?: return FoldDiyGestures.CONSUME
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val p = toPage(dragLayer, cl, ev.x, ev.y)
                val d = toPage(dragLayer, cl, downX, downY)
                when (handle) {
                    FoldDiySelection.HANDLE_ROTATE -> {
                        val a0 = Math.toDegrees(atan2((d.y - box.cy).toDouble(), (d.x - box.cx).toDouble())).toFloat()
                        val a1 = Math.toDegrees(atan2((p.y - box.cy).toDouble(), (p.x - box.cx).toDouble())).toFloat()
                        transform(launcher, cl, 1f, a1 - a0, box.cx, box.cy)
                    }
                    in FoldDiySelection.HANDLE_TL..FoldDiySelection.HANDLE_BR -> {
                        val opposite = 3 - handle // TL<->BR, TR<->BL
                        val a = box.corner(opposite)
                        val c = box.corner(handle)
                        val vx = c.x - a.x
                        val vy = c.y - a.y
                        val len2 = vx * vx + vy * vy
                        val px = c.x + (p.x - d.x)
                        val py = c.y + (p.y - d.y)
                        var k = if (len2 > 0f) ((px - a.x) * vx + (py - a.y) * vy) / len2 else 1f
                        k = snapScale(launcher, cl, k, a, vx, vy, box)
                        transform(launcher, cl, max(0.05f, k), 0f, a.x, a.y)
                    }
                    else -> edgeResize(launcher, cl, p.x - d.x, p.y - d.y, box)
                }
                FoldDiySelection.redraw()
                FoldDiyMode.onSelectionMoved()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finish(launcher)
        }
        return FoldDiyGestures.CONSUME
    }

    /** Snaps a corner scale so a moving edge meets a guide (unrotated selections only). */
    private fun snapScale(launcher: Launcher, cl: CellLayout, k: Float, a: PointF, vx: Float, vy: Float, box: FoldDiySelection.Box): Float {
        if (box.rotation != 0f || !FoldFreeCanvas.snapEnabled(launcher)) {
            cl.setFoldGuides(null)
            return k
        }
        val rect = RectF(minOf(a.x, a.x + vx * k), minOf(a.y, a.y + vy * k), maxOf(a.x, a.x + vx * k), maxOf(a.y, a.y + vy * k))
        val frame = FoldFreeCanvas.frame(launcher, cl)
        val threshold = FoldFreeCanvas.threshold(launcher, cl)
        val gx = FoldSnap.Guides()
        val rx = RectF(rect)
        val kx = if (abs(vx) > 0f && FoldSnap.snapResize(rx, if (vx >= 0) FoldSnap.RIGHT else FoldSnap.LEFT, others, frame, threshold, gx)) {
            abs(rx.width() / vx)
        } else {
            Float.NaN
        }
        val gy = FoldSnap.Guides()
        val ry = RectF(rect)
        val ky = if (abs(vy) > 0f && FoldSnap.snapResize(ry, if (vy >= 0) FoldSnap.BOTTOM else FoldSnap.TOP, others, frame, threshold, gy)) {
            abs(ry.height() / vy)
        } else {
            Float.NaN
        }
        val useX = !kx.isNaN() && (ky.isNaN() || abs(kx - k) <= abs(ky - k))
        guides.clear()
        val out = when {
            useX -> { guides.set(gx); kx }
            !ky.isNaN() -> { guides.set(gy); ky }
            else -> k
        }
        cl.setFoldGuides(guides)
        lastSig = FoldFreeCanvas.tickOnNewSnap(cl, guides, lastSig)
        return out
    }

    /**
     * Scales the selection by [k] and turns it by [rot] degrees about ([ax], [ay]) (page px),
     * from the states it had when the gesture began. Apps and folders scale their icon (40-250 %),
     * widgets and stacks their contents (30-300 %), stickers freely; red when a limit is hit or
     * the result would leave the page.
     */
    private fun transform(launcher: Launcher, cl: CellLayout, k: Float, rot: Float, ax: Float, ay: Float) {
        var invalid = false
        val px = cl.foldPitchX
        val py = cl.foldPitchY
        val padL = cl.paddingLeft.toFloat()
        val padT = cl.paddingTop.toFloat()
        val top = minOf(cl.foldReservedRows, cl.countY - 1)
        val minSpan = FoldDiyItems.minSpan(cl)
        var rotSnapped = rot
        if (rot != 0f && starts.size == 1) {
            val target = starts[0].second.style.rotation + rot
            val nearest = (target / 45f).roundToInt() * 45f
            if (abs(target - nearest) < ROTATION_SNAP) {
                rotSnapped = nearest - starts[0].second.style.rotation
                if (lastRotSnap != nearest) cl.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                lastRotSnap = nearest
            } else {
                lastRotSnap = Float.NaN
            }
        }
        val r0 = RectF()
        for ((v, s) in starts) {
            FoldDiyItems.rectOf(cl, s, r0)
            val border = s.spanX * px - r0.width()
            val borderY = s.spanY * py - r0.height()
            var style = s.style
            var spanX: Int
            var spanY: Int
            when {
                FoldDiyItems.isWidget(v) -> {
                    spanX = max(minSpan, (s.spanX * k).roundToInt())
                    spanY = max(minSpan, (s.spanY * k).roundToInt())
                    if (spanX != s.spanX || spanY != s.spanY) {
                        val s0 = if (s.style.widgetScale > 0f) s.style.widgetScale else 1f
                        val a0 = s.style.widgetAspect
                        val boxW = if (a0 > 0f) minOf(r0.width() / s0, a0 * r0.height() / s0) else r0.width() / s0
                        val boxH = if (a0 > 0f) boxW / a0 else r0.height() / s0
                        val w = spanX * px - border
                        val h = spanY * py - borderY
                        var sc = minOf(w / boxW, h / boxH)
                        if (sc < FoldItemStyles.MIN_WIDGET_SCALE || sc > FoldItemStyles.MAX_WIDGET_SCALE) {
                            invalid = true
                            sc = sc.coerceIn(FoldItemStyles.MIN_WIDGET_SCALE, FoldItemStyles.MAX_WIDGET_SCALE)
                            // keep the cells in step with the clamped scale
                            spanX = max(minSpan, ((boxW * sc + border) / px).roundToInt())
                            spanY = max(minSpan, ((boxH * sc + borderY) / py).roundToInt())
                        }
                        style = style.copy(widgetScale = (sc * 100f).roundToInt() / 100f, widgetAspect = boxW / boxH)
                    }
                }
                FoldDiyItems.isSticker(v) -> {
                    spanX = max(minSpan, (s.spanX * k).roundToInt())
                    spanY = max(minSpan, (s.spanY * k).roundToInt())
                }
                else -> {
                    val want = s.style.iconScale * k
                    val sc = want.coerceIn(FoldItemStyles.MIN_ICON_SCALE, FoldItemStyles.MAX_ICON_SCALE)
                    if (sc != want) invalid = true
                    val kk = sc / s.style.iconScale
                    spanX = max(1, (s.spanX * kk).roundToInt())
                    spanY = max(1, (s.spanY * kk).roundToInt())
                    style = style.copy(iconScale = sc)
                }
            }
            if (spanX > cl.countX || spanY > cl.countY - top) {
                invalid = true
                spanX = spanX.coerceAtMost(cl.countX)
                spanY = spanY.coerceAtMost(cl.countY - top)
            }
            // The item's centre, scaled and turned about the anchor
            val kc = if (spanX != s.spanX) (spanX * px - border) / r0.width() else k
            val c = FoldDiyItems.rotatePoint(
                ax + (r0.centerX() - ax) * kc, ay + (r0.centerY() - ay) * kc, ax, ay, rotSnapped,
            )
            val w = spanX * px - border
            val h = spanY * py - borderY
            var x = ((c.x - w / 2f - padL) / px).roundToInt()
            var y = ((c.y - h / 2f - padT) / py).roundToInt()
            val cx = x.coerceIn(0, cl.countX - spanX)
            val cy = y.coerceIn(top, cl.countY - spanY)
            if (cx != x || cy != y) invalid = true
            x = cx
            y = cy
            if (rotSnapped != 0f) style = style.copy(rotation = FoldItemStyles.normalizeDegrees(s.style.rotation + rotSnapped))
            FoldDiyItems.apply(launcher, v, s.copy(x = x, y = y, spanX = spanX, spanY = spanY, style = style), persist = false)
        }
        FoldDiySelection.invalid = invalid
    }

    /** One widget, stack or sticker: an edge handle changes its cells; contents aren't scaled. */
    private fun edgeResize(launcher: Launcher, cl: CellLayout, dxPx: Float, dyPx: Float, box: FoldDiySelection.Box) {
        val (v, s) = starts.singleOrNull() ?: return
        // The move in the item's own (unrotated) frame
        val local = FoldDiyItems.rotatePoint(dxPx, dyPx, 0f, 0f, -box.rotation)
        val r = FoldDiyItems.rectOf(cl, s, RectF())
        val edges: Int
        when (handle) {
            FoldDiySelection.HANDLE_LEFT -> { r.left += local.x; edges = FoldSnap.LEFT }
            FoldDiySelection.HANDLE_RIGHT -> { r.right += local.x; edges = FoldSnap.RIGHT }
            FoldDiySelection.HANDLE_TOP -> { r.top += local.y; edges = FoldSnap.TOP }
            else -> { r.bottom += local.y; edges = FoldSnap.BOTTOM }
        }
        if (box.rotation == 0f && FoldFreeCanvas.snapEnabled(launcher)) {
            FoldSnap.snapResize(r, edges, others, FoldFreeCanvas.frame(launcher, cl), FoldFreeCanvas.threshold(launcher, cl), guides)
            cl.setFoldGuides(guides)
            lastSig = FoldFreeCanvas.tickOnNewSnap(cl, guides, lastSig)
        }
        val px = cl.foldPitchX
        val py = cl.foldPitchY
        val r0 = FoldDiyItems.rectOf(cl, s, RectF())
        val bx = s.spanX * px - r0.width()
        val by = s.spanY * py - r0.height()
        val padL = cl.paddingLeft
        val padT = cl.paddingTop
        val top = minOf(cl.foldReservedRows, cl.countY - 1)
        // Provider minimum (as drawn at its scale), else a quarter cell
        val info = v.tag as ItemInfo
        val sc = s.style.widgetScale
        val minX = max(FoldDiyItems.minSpan(cl), if (FoldDiyItems.isWidget(v) && info.minSpanX > 0) (info.minSpanX * sc).roundToInt() else 0)
        val minY = max(FoldDiyItems.minSpan(cl), if (FoldDiyItems.isWidget(v) && info.minSpanY > 0) (info.minSpanY * sc).roundToInt() else 0)
        var sx = s.x
        var sy = s.y
        var ex = s.x + s.spanX
        var ey = s.y + s.spanY
        var invalid = false
        when (handle) {
            FoldDiySelection.HANDLE_LEFT -> {
                val want = ((r.left - padL) / px).roundToInt()
                sx = want.coerceIn(0, ex - minX)
                invalid = sx != want
            }
            FoldDiySelection.HANDLE_RIGHT -> {
                val want = ((r.right + bx - padL) / px).roundToInt()
                ex = want.coerceIn(sx + minX, cl.countX)
                invalid = ex != want
            }
            FoldDiySelection.HANDLE_TOP -> {
                val want = ((r.top - padT) / py).roundToInt()
                sy = want.coerceIn(top, ey - minY)
                invalid = sy != want
            }
            else -> {
                val want = ((r.bottom + by - padT) / py).roundToInt()
                ey = want.coerceIn(sy + minY, cl.countY)
                invalid = ey != want
            }
        }
        FoldDiySelection.invalid = invalid
        // A fit box from a scale would squash; contents relayout at the new cells instead
        val style = if (FoldDiyItems.isWidget(v)) s.style.copy(widgetAspect = 0f) else s.style
        FoldDiyItems.apply(launcher, v, s.copy(x = sx, y = sy, spanX = ex - sx, spanY = ey - sy, style = style), persist = false)
    }

    // ---- Two fingers ----

    private fun startPinch(launcher: Launcher, dragLayer: DragLayer, cl: CellLayout, ev: MotionEvent): Boolean {
        if (!beginTransform(launcher, cl)) return false
        pinchSpan0 = hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))
        pinchAngle0 = Math.toDegrees(atan2((ev.getY(1) - ev.getY(0)).toDouble(), (ev.getX(1) - ev.getX(0)).toDouble())).toFloat()
        anchor.set(union0.centerX(), union0.centerY())
        cl.setFoldGuides(null)
        mode = MODE_PINCH
        return true
    }

    private fun onPinch(launcher: Launcher, dragLayer: DragLayer, ev: MotionEvent): Int {
        val cl = page ?: return FoldDiyGestures.CONSUME
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (ev.pointerCount >= 2 && pinchSpan0 > 0f) {
                val span = hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))
                val angle = Math.toDegrees(atan2((ev.getY(1) - ev.getY(0)).toDouble(), (ev.getX(1) - ev.getX(0)).toDouble())).toFloat()
                var rot = angle - pinchAngle0
                if (rot > 180f) rot -= 360f
                if (rot < -180f) rot += 360f
                transform(launcher, cl, span / pinchSpan0, rot, anchor.x, anchor.y)
                FoldDiySelection.redraw()
                FoldDiyMode.onSelectionMoved()
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                finish(launcher)
                mode = MODE_BLOCKED // the rest of the gesture does nothing
            }
        }
        return FoldDiyGestures.CONSUME
    }

    // ---- End of a gesture ----

    /** Saves the live states (the gesture goes on with another kind of change). */
    private fun commitLive(launcher: Launcher) {
        for ((v, _) in starts) {
            val now = FoldDiyItems.capture(v) ?: continue
            FoldDiyItems.apply(launcher, v, now, persist = true)
        }
        page?.setFoldGuides(null)
    }

    private fun finish(launcher: Launcher) {
        val cl = page
        cl?.setFoldGuides(null)
        for ((v, s) in starts) {
            val now = FoldDiyItems.capture(v) ?: continue
            if (!now.sameAs(s)) FoldDiyItems.apply(launcher, v, now, persist = true)
        }
        FoldDiyUndo.recordChanged(launcher, befores.values)
        befores.clear()
        starts = emptyList()
        if (FoldDiySelection.invalid) flashInvalid() else FoldDiySelection.redraw()
        FoldDiyMode.onSelectionMoved()
    }

    /** Shows the red outline for a moment (a locked item, a limit). */
    @JvmStatic
    fun flashInvalid() {
        FoldDiySelection.invalid = true
        FoldDiySelection.redraw()
        val cl = FoldDiySelection.page() ?: return
        cl.postDelayed({
            FoldDiySelection.invalid = false
            FoldDiySelection.redraw()
        }, 450L)
    }

    // ---- Pages and coordinates ----

    private val tmp = android.graphics.Rect()

    /** The visible free-canvas page under drag layer point ([x], [y]). */
    @JvmStatic
    fun pageAt(launcher: Launcher, dragLayer: DragLayer, x: Float, y: Float): CellLayout? {
        val ws = launcher.workspace ?: return null
        for (i in 0 until ws.childCount) {
            val cl = ws.getChildAt(i) as? CellLayout ?: continue
            if (!cl.isShown || !cl.isFoldFreeCanvas) continue
            dragLayer.getDescendantRectRelativeToSelf(cl, tmp)
            if (tmp.contains(x.toInt(), y.toInt())) return cl
        }
        return null
    }

    @JvmStatic
    fun toPage(dragLayer: DragLayer, cl: CellLayout, x: Float, y: Float): PointF {
        val p = floatArrayOf(x, y)
        dragLayer.mapCoordInSelfToDescendant(cl, p)
        return PointF(p[0], p[1])
    }
}
