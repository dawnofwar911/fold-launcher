package app.lawnchair.diy

import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import com.android.launcher3.BubbleTextView
import com.android.launcher3.CellLayout
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.widget.LauncherAppWidgetHostView
import com.android.launcher3.widget.util.WidgetSizes
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Fold Launcher: DIY Home's model of a desktop item - where it is (page, sub-cell, spans) and how
 * it is drawn (its [FoldItemStyles.Style]: size, rotation, z order, lock, group) - and the one
 * place that puts an item into a given [State], live (while a finger moves) or saved.
 *
 * Every DIY operation (move, nudge, scale, rotate, align, layer, lock, group, undo/redo) is
 * "capture the states, compute new ones, [apply] them", so Undo only has to keep states.
 * Stickers ([FoldStickers]) are items too: negative ids, saved in their own table.
 */
object FoldDiyItems {

    data class State(
        val id: Int,
        val screenId: Int,
        val x: Int,
        val y: Int,
        val spanX: Int,
        val spanY: Int,
        val style: FoldItemStyles.Style,
    ) {
        fun sameAs(o: State?) = o != null && o.screenId == screenId && o.x == x && o.y == y &&
            o.spanX == spanX && o.spanY == spanY && o.style == style
    }

    private val tmpRect = Rect()

    /** The page [view] is on, when it is a desktop item. */
    @JvmStatic
    fun pageOf(view: View?): CellLayout? = view?.parent?.parent as? CellLayout

    /** Whether [view] is a desktop item (app, folder, pair, widget, stack or sticker). */
    @JvmStatic
    fun isDesktopItem(view: View?): Boolean {
        val info = view?.tag as? ItemInfo ?: return false
        return info.container == Favorites.CONTAINER_DESKTOP && pageOf(view) != null &&
            view.layoutParams is CellLayoutLayoutParams
    }

    @JvmStatic
    fun isSticker(view: View?): Boolean = view is FoldStickerView

    @JvmStatic
    fun isWidget(view: View?): Boolean = view is LauncherAppWidgetHostView

    /** The item's view on the desktop, by id (stickers included), or null. */
    @JvmStatic
    fun viewFor(launcher: Launcher, id: Int): View? {
        if (id < 0) return FoldStickers.viewFor(launcher, id)
        val ws = launcher.workspace ?: return null
        return ws.mapOverItems { info, v ->
            info != null && info.id == id && info.container == Favorites.CONTAINER_DESKTOP && v.parent?.parent is CellLayout
        }
    }

    /** The item as it is now. */
    @JvmStatic
    fun capture(view: View?): State? {
        val info = view?.tag as? ItemInfo ?: return null
        if (info.container != Favorites.CONTAINER_DESKTOP) return null
        val lp = view.layoutParams as? CellLayoutLayoutParams ?: return null
        return State(
            id = info.id,
            screenId = info.screenId,
            x = lp.cellX,
            y = lp.cellY,
            spanX = lp.cellHSpan,
            spanY = lp.cellVSpan,
            style = FoldItemStyles.get(info.id) ?: FoldItemStyles.Style(),
        )
    }

    /** The footprint of [st] on [cl], in the page's pixels. */
    @JvmStatic
    fun rectOf(cl: CellLayout, st: State, out: RectF): RectF {
        cl.cellToRect(st.x, st.y, st.spanX, st.spanY, tmpRect)
        out.set(tmpRect)
        return out
    }

    /** The footprint of [view] (as laid out), in the page's pixels. */
    @JvmStatic
    fun rectOf(cl: CellLayout, view: View, out: RectF): RectF {
        FoldFreeCanvas.footprint(cl, view, out)
        return out
    }

    /** The axis-aligned bounds of [r] turned by [degrees] about its centre. */
    @JvmStatic
    fun rotatedBounds(r: RectF, degrees: Float, out: RectF): RectF {
        if (degrees == 0f) {
            out.set(r)
            return out
        }
        val a = Math.toRadians(degrees.toDouble())
        val c = kotlin.math.abs(cos(a)).toFloat()
        val s = kotlin.math.abs(sin(a)).toFloat()
        val hw = (r.width() * c + r.height() * s) / 2f
        val hh = (r.width() * s + r.height() * c) / 2f
        out.set(r.centerX() - hw, r.centerY() - hh, r.centerX() + hw, r.centerY() + hh)
        return out
    }

    /** Turns ([x], [y]) by [degrees] about ([cx], [cy]). */
    @JvmStatic
    fun rotatePoint(x: Float, y: Float, cx: Float, cy: Float, degrees: Float): PointF {
        if (degrees == 0f) return PointF(x, y)
        val a = Math.toRadians(degrees.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        val dx = x - cx
        val dy = y - cy
        return PointF(cx + dx * c - dy * s, cy + dx * s + dy * c)
    }

    /** Whether the page point ([px], [py]) is on [view], its rotation included. */
    @JvmStatic
    fun hits(cl: CellLayout, view: View, px: Float, py: Float, slop: Float = 0f): Boolean {
        val r = rectOf(cl, view, RectF())
        val p = rotatePoint(px, py, r.centerX(), r.centerY(), -view.rotation)
        r.inset(-slop, -slop)
        return r.contains(p.x, p.y)
    }

    /** The top-most visible desktop item on [cl] at page point ([px], [py]). */
    @JvmStatic
    fun itemAt(cl: CellLayout, px: Float, py: Float): View? {
        val c = cl.shortcutsAndWidgets
        for (i in c.childCount - 1 downTo 0) {
            val v = c.getChildAt(i)
            if (v.visibility != View.VISIBLE || !isDesktopItem(v)) continue
            if (hits(cl, v, px, py)) return v
        }
        return null
    }

    /** The smallest span (sub-cells) an item may be resized to: a quarter cell. */
    @JvmStatic
    fun minSpan(cl: CellLayout): Int = max(1, FineGrid.multiplier(cl.context) / 4)

    /**
     * Puts [view] into [st]. Live ([persist] false) changes only the view and the in-memory
     * style; saved writes the favorites row (or the sticker row) and the style. Returns false
     * when the item's page has gone.
     */
    @JvmStatic
    fun apply(launcher: Launcher, view: View, st: State, persist: Boolean): Boolean {
        val info = view.tag as? ItemInfo ?: return false
        val from = pageOf(view) ?: return false
        val ws = launcher.workspace ?: return false
        val to = ws.getScreenWithId(st.screenId) ?: return false
        val lp = view.layoutParams as? CellLayoutLayoutParams ?: return false
        val oldZ = FoldItemStyles.z(info.id)
        val spansChanged = lp.cellHSpan != st.spanX || lp.cellVSpan != st.spanY
        val oldStyle = FoldItemStyles.get(info.id) ?: FoldItemStyles.Style()

        if (persist) FoldItemStyles.set(launcher, st.id, st.style) else FoldItemStyles.setLive(st.id, st.style)
        val sticker = view is FoldStickerView
        if (!sticker) from.markCellsAsUnoccupiedForView(view)
        info.spanX = st.spanX
        info.spanY = st.spanY
        if (from !== to) {
            from.removeView(view)
            if (sticker) {
                FoldStickers.addToPage(launcher, to, view as FoldStickerView, st)
            } else {
                ws.addInScreen(view, Favorites.CONTAINER_DESKTOP, st.screenId, st.x, st.y, st.spanX, st.spanY)
            }
        } else {
            lp.cellX = st.x
            lp.cellY = st.y
            lp.tmpCellX = st.x
            lp.tmpCellY = st.y
            lp.useTmpCoords = false
            lp.cellHSpan = st.spanX
            lp.cellVSpan = st.spanY
            if (!sticker) to.markCellsAsOccupiedForView(view)
        }
        FoldItemStyles.apply(view, true)
        if (view is BubbleTextView && oldStyle.hideLabel != st.style.hideLabel) {
            view.setTextVisibility(!FoldItemStyles.hidesLabel(info))
        }
        if (from !== to || oldZ != st.style.z) to.foldApplyZ(view)
        view.requestLayout()
        (view.parent as? View)?.requestLayout()
        view.invalidate()
        if (persist) {
            info.screenId = st.screenId
            info.cellX = st.x
            info.cellY = st.y
            if (sticker) {
                FoldStickers.saveGeometry(launcher, view as FoldStickerView, st)
            } else {
                launcher.modelWriter.modifyItemInDatabase(
                    info, Favorites.CONTAINER_DESKTOP, st.screenId, st.x, st.y, st.spanX, st.spanY,
                )
                if (view is LauncherAppWidgetHostView && (spansChanged || oldStyle.widgetScale != st.style.widgetScale ||
                        oldStyle.widgetAspect != st.style.widgetAspect)
                ) {
                    val box = widgetBoxSpans(to, st)
                    WidgetSizes.updateWidgetSizeRanges(view, launcher, box[0], box[1])
                }
            }
        }
        to.invalidate()
        FoldDiyMode.invalidateOverlay()
        return true
    }

    /** The spans a widget is laid out at (its cells / scale, or its fit box), for its provider. */
    @JvmStatic
    fun widgetBoxSpans(cl: CellLayout, st: State): IntArray {
        val s = st.style.widgetScale
        if (s == 1f && st.style.widgetAspect <= 0f) return intArrayOf(st.spanX, st.spanY)
        val px = cl.foldPitchX
        val py = cl.foldPitchY
        val r = rectOf(cl, st, RectF())
        val bx = px * st.spanX - r.width()
        val by = py * st.spanY - r.height()
        val a = st.style.widgetAspect
        val boxW: Float
        val boxH: Float
        if (a > 0f) {
            boxW = minOf(r.width() / s, a * r.height() / s)
            boxH = boxW / a
        } else {
            boxW = r.width() / s
            boxH = r.height() / s
        }
        return intArrayOf(
            max(1, ((boxW + bx) / px).roundToInt()),
            max(1, ((boxH + by) / py).roundToInt()),
        )
    }
}
