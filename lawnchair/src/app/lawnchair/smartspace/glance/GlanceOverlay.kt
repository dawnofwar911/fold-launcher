package app.lawnchair.smartspace.glance

import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import com.android.launcher3.Utilities
import com.android.launcher3.Workspace
import com.android.launcher3.views.BaseDragLayer

/**
 * Fold Launcher: keeps one live Glance at the top of the home screen while the pages scroll
 * ([GlancePlacement.EVERY_PAGE]).
 *
 * Every page keeps an empty slot view in row 0 (so the grid, drops and resizes avoid it). The
 * Glance itself lives in a layer just above the Workspace (below the hotseat, all apps and
 * folders) and, before each frame, copies the slot of the page in view: its size, its position
 * with the page scroll taken out (so it doesn't slide sideways), its scale, and the alpha and
 * visibility of the page and Workspace. That way it follows every state animation (spring-loaded,
 * overview, all apps, -1 screen) the same way the pages do, without hooking into each one.
 */
class GlanceOverlay(private val workspace: Workspace<*>, private val glance: View) :
    ViewTreeObserver.OnPreDrawListener {

    private val layer = FrameLayout(workspace.context)
    private val coord = FloatArray(2)

    init {
        val parent = workspace.parent as ViewGroup
        (glance.parent as? ViewGroup)?.removeView(glance)
        layer.addView(glance, FrameLayout.LayoutParams(0, 0))
        glance.pivotX = 0f
        glance.pivotY = 0f
        // Drawn from the drag layer's origin, like the Workspace's own coordinates.
        val lp = BaseDragLayer.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        lp.ignoreInsets = true
        parent.addView(layer, parent.indexOfChild(workspace) + 1, lp)
        workspace.viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onPreDraw(): Boolean {
        sync()
        return true
    }

    private fun sync() {
        val slot = workspace.currentGlanceSlot
        val page = slot?.parent?.parent as? View
        if (slot == null || page == null || slot.width == 0) {
            glance.visibility = View.INVISIBLE
            return
        }

        val lp = glance.layoutParams
        if (lp.width != slot.width || lp.height != slot.height) {
            lp.width = slot.width
            lp.height = slot.height
            glance.layoutParams = lp
        }

        // Where the slot is drawn now, in the layer's coordinates (same origin as the workspace's
        // parent), including every scale and translation on the way up.
        coord[0] = 0f
        coord[1] = 0f
        val scale = Utilities.getDescendantCoordRelativeToAncestor(slot, workspace.parent as View, coord, false)
        // Take out how far the pages have scrolled away from the page in view.
        val pageIndex = workspace.indexOfChild(page)
        val scrollOffset = (workspace.scrollX - workspace.getScrollForPage(pageIndex)) * workspace.scaleX
        glance.translationX = coord[0] + scrollOffset
        glance.translationY = coord[1]
        glance.scaleX = scale
        glance.scaleY = scale

        val alpha = visibleAlpha(slot.parent as View)
        glance.alpha = alpha
        glance.visibility = if (alpha > 0.01f) View.VISIBLE else View.INVISIBLE
    }

    /** The alpha the slot's page is drawn with, or 0 when it or an ancestor is hidden. */
    private fun visibleAlpha(from: View): Float {
        val stop = workspace.parent as View
        var alpha = 1f
        var view: View? = from
        while (view != null && view !== stop) {
            if (view.visibility != View.VISIBLE) return 0f
            alpha *= view.alpha
            view = view.parent as? View
        }
        return alpha
    }
}
