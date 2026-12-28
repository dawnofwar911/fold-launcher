package app.lawnchair.diy

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.BubbleTextView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.Utilities
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.util.Themes
import com.android.launcher3.views.BaseDragLayer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Fold Launcher: free resizing of an app icon or folder in DIY mode, like Good Lock's Home Up.
 *
 * [Session] scales one icon smoothly (40-250 %) about an anchor - the opposite corner for a corner
 * handle, the centre for a pinch - with its footprint (the sub-cells it takes) following, so the
 * label stays under the icon. Live changes stay in memory; [Session.commit] saves the icon size
 * ([FoldItemStyles]) and the spans and position (favorites table), and records Undo.
 *
 * [FoldIconResizeFrame] is the selection shown when an icon is tapped in DIY mode: an outline
 * with four corner handles. Dragging a handle resizes, snapping the moving edges to other items'
 * edges, centres and sizes, the margins and the centre lines ([FoldSnap]). A tap elsewhere
 * closes it.
 */
class FoldIconResizeFrame(context: Context) : AbstractFloatingView(context, null) {

    /** One resize gesture on one icon. */
    class Session(val launcher: Launcher, val view: View) {
        val cl: CellLayout? = view.parent?.parent as? CellLayout
        private val info = view.tag as ItemInfo
        private val lp = view.layoutParams as CellLayoutLayoutParams
        private val undo = FoldDiyUndo.capture(info, view)
        private val startStyle = FoldItemStyles.get(info.id) ?: FoldItemStyles.Style()
        val startScale = startStyle.iconScale
        private val x0 = lp.cellX
        private val y0 = lp.cellY
        private val sx0 = lp.cellHSpan
        private val sy0 = lp.cellVSpan
        var scale = startScale
            private set

        init {
            cl?.markCellsAsUnoccupiedForView(view)
        }

        /** The footprint at the start, in page coordinates. */
        fun startRect(out: RectF) {
            val r = android.graphics.Rect()
            cl?.cellToRect(x0, y0, sx0, sy0, r)
            out.set(r)
        }

        /**
         * Scales to [factor] times the starting size; ([ax], [ay]) is the anchor as a fraction of
         * the starting footprint (0,0 = top-left stays put, 0.5,0.5 = centre).
         */
        fun applyFactor(factor: Float, ax: Float, ay: Float) {
            val cl = cl ?: return
            val s = (startScale * factor).coerceIn(FoldItemStyles.MIN_ICON_SCALE, FoldItemStyles.MAX_ICON_SCALE)
            val k = s / startScale
            val nx = max(1, (sx0 * k).roundToInt()).coerceAtMost(cl.countX)
            val ny = max(1, (sy0 * k).roundToInt()).coerceAtMost(cl.countY - cl.foldReservedRows)
            val x = (x0 + ax * sx0 - ax * nx).roundToInt().coerceIn(0, cl.countX - nx)
            val top = minOf(cl.foldReservedRows, cl.countY - ny)
            val y = (y0 + ay * sy0 - ay * ny).roundToInt().coerceIn(top, cl.countY - ny)
            scale = s
            FoldItemStyles.setLive(info.id, startStyle.copy(iconScale = s))
            FoldItemStyles.apply(view, true)
            if (lp.cellX != x || lp.cellY != y || lp.cellHSpan != nx || lp.cellVSpan != ny) {
                lp.cellX = x
                lp.cellY = y
                lp.tmpCellX = x
                lp.tmpCellY = y
                lp.cellHSpan = nx
                lp.cellVSpan = ny
            }
            view.requestLayout()
            if (view is FolderIcon) view.invalidate()
        }

        /** Saves the new size and place, and records Undo. */
        fun commit() {
            val cl = cl ?: return
            info.spanX = lp.cellHSpan
            info.spanY = lp.cellVSpan
            cl.markCellsAsOccupiedForView(view)
            FoldItemStyles.set(launcher, info.id, startStyle.copy(iconScale = scale))
            if (scale != startScale || lp.cellX != x0 || lp.cellY != y0 || lp.cellHSpan != sx0 || lp.cellVSpan != sy0) {
                launcher.modelWriter.modifyItemInDatabase(
                    info, Favorites.CONTAINER_DESKTOP, info.screenId,
                    lp.cellX, lp.cellY, lp.cellHSpan, lp.cellVSpan,
                )
                FoldDiyUndo.push(undo)
            }
            cl.setFoldGuides(null)
        }
    }

    private var launcher: Launcher? = null
    private var target: View? = null
    private var session: Session? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handleRadius = Utilities.dpToPx(7f).toFloat()
    private val touchRadius = Utilities.dpToPx(24f).toFloat()
    private val margin = Utilities.dpToPx(12f)
    private val guides = FoldSnap.Guides()
    private var lastSig = 0L

    // The corner being dragged: anchor fractions and the start geometry (page coordinates).
    private var anchorX = 0f
    private var anchorY = 0f
    private val start = RectF()
    private var downX = 0f
    private var downY = 0f
    private var pageScale = 1f

    init {
        setWillNotDraw(false)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = Utilities.dpToPx(1.5f).toFloat()
    }

    private fun bind(launcher: Launcher, view: View) {
        this.launcher = launcher
        this.target = view
        val accent = Themes.getColorAccent(context)
        paint.color = accent
        handlePaint.color = ColorUtils.blendARGB(accent, android.graphics.Color.WHITE, 0.35f)
        reposition()
    }

    /** Puts the frame around the icon's footprint (drag layer coordinates). */
    fun reposition() {
        val launcher = launcher ?: return
        val view = target ?: return
        val cl = view.parent?.parent as? CellLayout ?: return
        val r = RectF()
        FoldFreeCanvas.footprint(cl, view, r)
        val tl = floatArrayOf(r.left, r.top)
        val br = floatArrayOf(r.right, r.bottom)
        launcher.dragLayer.getDescendantCoordRelativeToSelf(cl, tl)
        launcher.dragLayer.getDescendantCoordRelativeToSelf(cl, br)
        val lp = layoutParams as? BaseDragLayer.LayoutParams ?: return
        lp.customPosition = true
        lp.x = tl[0].roundToInt() - margin
        lp.y = tl[1].roundToInt() - margin
        lp.width = (br[0] - tl[0]).roundToInt() + 2 * margin
        lp.height = (br[1] - tl[1]).roundToInt() + 2 * margin
        requestLayout()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val m = margin.toFloat()
        val l = m
        val t = m
        val r = width - m
        val b = height - m
        val corner = Utilities.dpToPx(8f).toFloat()
        canvas.drawRoundRect(l, t, r, b, corner, corner, paint)
        for ((x, y) in listOf(l to t, r to t, l to b, r to b)) {
            canvas.drawCircle(x, y, handleRadius, handlePaint)
            canvas.drawCircle(x, y, handleRadius, paint)
        }
    }

    /** The corner under (x, y) in drag layer coordinates: 0 TL, 1 TR, 2 BL, 3 BR, or -1. */
    private fun cornerAt(x: Float, y: Float): Int {
        val lp = layoutParams as? BaseDragLayer.LayoutParams ?: return -1
        val l = lp.x + margin.toFloat()
        val t = lp.y + margin.toFloat()
        val r = lp.x + lp.width - margin.toFloat()
        val b = lp.y + lp.height - margin.toFloat()
        val corners = arrayOf(l to t, r to t, l to b, r to b)
        var best = -1
        var bestD = touchRadius
        corners.forEachIndexed { i, (cx, cy) ->
            val d = abs(cx - x) + abs(cy - y)
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            val corner = cornerAt(ev.x, ev.y)
            if (corner >= 0) {
                beginResize(corner, ev.x, ev.y)
                return true
            }
            close(false)
        }
        return false
    }

    private fun beginResize(corner: Int, x: Float, y: Float) {
        val launcher = launcher ?: return
        val view = target ?: return
        val s = Session(launcher, view)
        val cl = s.cl ?: return
        session = s
        // The opposite corner stays put.
        anchorX = if (corner == 0 || corner == 2) 1f else 0f
        anchorY = if (corner == 0 || corner == 1) 1f else 0f
        s.startRect(start)
        downX = x
        downY = y
        pageScale = FoldFreeCanvas.scaleOf(launcher, cl)
        lastSig = 0L
    }

    override fun onControllerTouchEvent(ev: MotionEvent): Boolean {
        val s = session ?: return false
        val launcher = launcher ?: return false
        val cl = s.cl ?: return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                // The dragged corner's new place, in page pixels.
                val ax = start.left + anchorX * start.width()
                val ay = start.top + anchorY * start.height()
                val cx0 = start.left + (1 - anchorX) * start.width()
                val cy0 = start.top + (1 - anchorY) * start.height()
                val px = cx0 + (ev.x - downX) / pageScale
                val py = cy0 + (ev.y - downY) / pageScale
                // Uniform scale: the move projected on the diagonal.
                val vx = cx0 - ax
                val vy = cy0 - ay
                val len2 = vx * vx + vy * vy
                var k = if (len2 > 0f) ((px - ax) * vx + (py - ay) * vy) / len2 else 1f
                k = snapFactor(launcher, cl, k, ax, ay, vx, vy)
                s.applyFactor(k, anchorX, anchorY)
                reposition()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                s.commit()
                session = null
                post { reposition() }
            }
        }
        return true
    }

    /** Snaps the moving edges (one axis at a time, the closer snap wins) and returns the factor. */
    private fun snapFactor(launcher: Launcher, cl: CellLayout, k: Float, ax: Float, ay: Float, vx: Float, vy: Float): Float {
        if (!FoldFreeCanvas.snapEnabled(launcher)) {
            cl.setFoldGuides(null)
            lastSig = 0L
            return k
        }
        val rect = RectF(
            minOf(ax, ax + vx * k), minOf(ay, ay + vy * k),
            maxOf(ax, ax + vx * k), maxOf(ay, ay + vy * k),
        )
        val others = FoldFreeCanvas.itemRects(cl, target)
        val frame = FoldFreeCanvas.frame(launcher, cl)
        val threshold = FoldFreeCanvas.threshold(launcher, cl)
        val xEdge = if (vx >= 0) FoldSnap.RIGHT else FoldSnap.LEFT
        val yEdge = if (vy >= 0) FoldSnap.BOTTOM else FoldSnap.TOP

        val gx = FoldSnap.Guides()
        val rx = RectF(rect)
        val kx = if (FoldSnap.snapResize(rx, xEdge, others, frame, threshold, gx) && abs(vx) > 0f) {
            abs(rx.width() / vx)
        } else {
            Float.NaN
        }
        val gy = FoldSnap.Guides()
        val ry = RectF(rect)
        val ky = if (FoldSnap.snapResize(ry, yEdge, others, frame, threshold, gy) && abs(vy) > 0f) {
            abs(ry.height() / vy)
        } else {
            Float.NaN
        }
        val useX = !kx.isNaN() && (ky.isNaN() || abs(kx - k) <= abs(ky - k))
        val useY = !useX && !ky.isNaN()
        guides.clear()
        val out = when {
            useX -> { guides.set(gx); kx }
            useY -> { guides.set(gy); ky }
            else -> k
        }
        cl.setFoldGuides(guides)
        lastSig = FoldFreeCanvas.tickOnNewSnap(cl, guides, lastSig)
        return out
    }

    override fun handleClose(animate: Boolean) {
        session?.commit()
        session = null
        (target?.parent?.parent as? CellLayout)?.setFoldGuides(null)
        (parent as? android.view.ViewGroup)?.removeView(this)
        if (current === this) current = null
    }

    override fun isOfType(type: Int): Boolean = type and AbstractFloatingView.TYPE_WIDGET_RESIZE_FRAME != 0

    private fun markOpen() {
        mIsOpen = true
    }

    companion object {
        private var current: FoldIconResizeFrame? = null

        /** Whether [info] can be resized this way (an app, shortcut, folder or pair on the desktop). */
        @JvmStatic
        fun canResize(info: ItemInfo?): Boolean =
            info != null && info.container == Favorites.CONTAINER_DESKTOP && FineGrid.isIconLike(info)

        /** Selects [view] (DIY mode tap): shows the frame with corner handles around it. */
        @JvmStatic
        @SuppressLint("ClickableViewAccessibility")
        fun show(launcher: Launcher, view: View) {
            if (!canResize(view.tag as? ItemInfo) || view.parent?.parent !is CellLayout) return
            AbstractFloatingView.closeAllOpenViews(launcher)
            val frame = FoldIconResizeFrame(launcher)
            val lp = BaseDragLayer.LayoutParams(0, 0)
            lp.customPosition = true
            frame.layoutParams = lp
            launcher.dragLayer.addView(frame)
            frame.markOpen()
            frame.bind(launcher, view)
            current = frame
        }

        /** Closes the selection, if any. */
        @JvmStatic
        fun dismiss() {
            current?.close(false)
            current = null
        }
    }
}
