package app.lawnchair.hotseat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import app.lawnchair.theme.color.tokens.ColorTokens
import com.android.launcher3.Launcher
import com.android.launcher3.R

/**
 * Origami: the small accent handle above a dock that opens a tray (Swipe-up tray, or Two rows +
 * pages resting at one row). Tap it, or swipe up on the dock ([HomeDockTrayTouchController]).
 * The touch target is larger than the 28 × 4 dp bar it draws.
 */
class HomeDockTrayHandle(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorTokens.ColorAccent.resolveColor(context)
    }
    private val bar = RectF()

    init {
        contentDescription = context.getString(R.string.fold_home_dock_tray_open)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            runCatching { Launcher.getLauncher(context) }.getOrNull()?.let { HomeDockTray.open(it, "handle") }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = 28f * density
        val h = 4f * density
        bar.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        canvas.drawRoundRect(bar, h / 2f, h / 2f, paint)
    }

    companion object {
        /** Touch target size in dp. */
        const val WIDTH_DP = 64
        const val HEIGHT_DP = 16
    }
}
