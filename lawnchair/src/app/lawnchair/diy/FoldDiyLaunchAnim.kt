package app.lawnchair.diy

import android.graphics.RectF
import android.view.View
import app.lawnchair.preferences.PreferenceManager
import com.android.launcher3.Launcher
import com.android.launcher3.Utilities
import kotlin.math.hypot

/**
 * Fold Launcher: "Animate overlapping items on launch" (One UI 8 Home Up, DIY Home settings).
 * When an app is opened from under other items on a free-canvas page (a shape or sticker on top
 * of its icon, say), those items slide away from the icon and fade while the app opens, so the
 * launch isn't hidden behind them; they come back a moment later. Off by default.
 */
object FoldDiyLaunchAnim {

    private const val OUT_MS = 160L
    private const val BACK_DELAY_MS = 900L
    private const val BACK_MS = 240L

    @JvmStatic
    fun onLaunch(launcher: Launcher, icon: View) {
        if (FoldDiyMode.isActive(launcher)) return
        if (!PreferenceManager.getInstance(launcher).foldDiyOverlapAnimation.get()) return
        val cl = FoldDiyItems.pageOf(icon) ?: return
        if (!cl.isFoldFreeCanvas) return
        val c = cl.shortcutsAndWidgets
        val idx = c.indexOfChild(icon)
        if (idx < 0) return
        val t = RectF()
        val mine = FoldDiyItems.rotatedBounds(FoldDiyItems.rectOf(cl, icon, t), icon.rotation, RectF())
        val push = Utilities.dpToPx(14f).toFloat()
        for (i in idx + 1 until c.childCount) {
            val o = c.getChildAt(i)
            if (o.visibility != View.VISIBLE || !FoldDiyItems.isDesktopItem(o)) continue
            val b = FoldDiyItems.rotatedBounds(FoldDiyItems.rectOf(cl, o, t), o.rotation, RectF())
            if (!RectF.intersects(mine, b)) continue
            var dx = b.centerX() - mine.centerX()
            var dy = b.centerY() - mine.centerY()
            val len = hypot(dx, dy)
            if (len < 1f) {
                dx = 0f
                dy = -1f
            } else {
                dx /= len
                dy /= len
            }
            val tx0 = o.translationX
            val ty0 = o.translationY
            o.animate().cancel()
            o.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f)
                .translationX(tx0 + dx * push).translationY(ty0 + dy * push)
                .setDuration(OUT_MS)
                .withEndAction {
                    o.animate().alpha(1f).scaleX(1f).scaleY(1f).translationX(tx0).translationY(ty0)
                        .setStartDelay(BACK_DELAY_MS).setDuration(BACK_MS)
                        .withEndAction { o.animate().setStartDelay(0L) }
                        .start()
                }
                .start()
        }
    }
}
