package app.lawnchair.smartspace.glance

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import com.android.launcher3.Launcher
import com.android.launcher3.Utilities
import com.android.launcher3.Workspace
import com.android.launcher3.views.BaseDragLayer

/**
 * Origami: keeps one live Glance at the top of the home screen while the pages scroll
 * ([GlancePlacement.EVERY_PAGE]).
 *
 * Every page keeps an empty slot view in row 0 (so the grid, drops and resizes avoid it). The
 * Glance itself lives in a layer just above the Workspace (below the hotseat, all apps and
 * folders) and, before each frame, copies the slot of the page in view: its size, its position
 * with the page scroll taken out (so it doesn't slide sideways), its scale, and the alpha and
 * visibility of the page and Workspace. That way it follows every state animation (spring-loaded,
 * overview, all apps, -1 screen) the same way the pages do, without hooking into each one.
 *
 * Copying alpha alone isn't enough behind the drawer: with the drawer blur on, the workspace stays
 * fully opaque under the see-through drawer and is only blurred (the depth blur is set on the
 * Workspace and hotseat views themselves), so a sibling layer would show through sharp on top of
 * the drawer's search bar and tabs. So the layer is also registered as a depth blur target, fades
 * out with the all-apps transition progress, and hides (with a short fade) in recents/overview
 * states. With a folder open it stays: the layer sits under the launcher scrim and copies the
 * workspace's scale, so it dims and shrinks (and blurs, as a depth target) exactly like the page
 * behind the folder, the same as the pinned and widget placements, which live in the page.
 */
class GlanceOverlay(private val workspace: Workspace<*>, private val glance: View) :
    ViewTreeObserver.OnPreDrawListener {

    /** The Glance itself, drawn over the slot of the page in view (the unfold reads its content). */
    val glanceView: View get() = glance

    private val layer = FrameLayout(workspace.context)
    private val coord = FloatArray(2)
    private val launcher: Launcher = Launcher.getLauncher(workspace.context)
    private var blurRegistered = false

    // 1 = shown, 0 = hidden for a state or folder; faded briefly between the two.
    private var hideAlpha = 1f
    private var hideTarget = 1f
    private var hideAnim: ValueAnimator? = null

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
        if (!blurRegistered) {
            // Blurred with the workspace by depth (all apps, folders, widgets sheet).
            launcher.addDepthBlurTarget(layer)
            blurRegistered = true
        }
        updateHideTarget()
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

        val alpha = visibleAlpha(slot.parent as View) * drawerAlpha() * hideAlpha
        glance.alpha = alpha
        glance.visibility = if (alpha > 0.01f) View.VISIBLE else View.INVISIBLE
    }

    /**
     * 1 on the home screen, fading to 0 by the time the drawer is halfway up (all-apps progress
     * runs from 1 on home to 0 with the drawer open), so it never shows over the drawer.
     */
    private fun drawerAlpha(): Float {
        val progress = launcher.allAppsController?.progress ?: 1f
        return ((progress - DRAWER_FADE_END) / (1f - DRAWER_FADE_END)).coerceIn(0f, 1f)
    }

    /**
     * Hidden in recents/overview (and launcher-behind-app) states. Fold: not for an open folder
     * any more; it is dimmed by the scrim and scaled with the workspace like the page behind it.
     */
    private fun updateHideTarget() {
        val state = launcher.stateManager?.state
        val shown = state == null || !state.isRecentsViewVisible
        // Fold: the Glance stays at full opacity in DIY Home (its rows stay reserved; DIY Home's
        // toolbar is at the bottom and nothing of DIY Home sits over the Glance rows)
        val target = if (!shown) 0f else 1f
        if (target == hideTarget) return
        hideTarget = target
        hideAnim?.cancel()
        hideAnim = ValueAnimator.ofFloat(hideAlpha, target).apply {
            duration = HIDE_FADE_MS
            addUpdateListener {
                hideAlpha = it.animatedValue as Float
                sync()
            }
            start()
        }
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

    private companion object {
        const val DRAWER_FADE_END = 0.5f
        const val HIDE_FADE_MS = 150L
    }
}
