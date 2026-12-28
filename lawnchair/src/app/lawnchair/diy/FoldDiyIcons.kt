package app.lawnchair.diy

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Fold Launcher: the DIY Home editor's line icons (toolbar, joystick, arrange panel), drawn in
 * code on a 24-unit grid so they need no resources and stay crisp at any size.
 */
class FoldDiyIcons(private val glyph: Int, color: Int) : Drawable() {

    companion object {
        const val UP = 0
        const val DOWN = 1
        const val LEFT = 2
        const val RIGHT = 3
        const val LOCK = 4
        const val UNLOCK = 5
        const val DELETE = 6
        const val GROUP = 7
        const val UNGROUP = 8
        const val MATCH = 9
        const val LAYER_UP = 10
        const val LAYER_DOWN = 11
        const val UNDO = 12
        const val REDO = 13
        const val MORE = 14
        const val STICKER = 15
        const val ARRANGE = 16
        const val ALIGN_L = 17
        const val ALIGN_CH = 18
        const val ALIGN_R = 19
        const val ALIGN_T = 20
        const val ALIGN_CV = 21
        const val ALIGN_B = 22
        const val DIST_H = 23
        const val DIST_V = 24
        const val TIDY = 25
        const val RESET_SIZE = 26
        const val RESET_ROT = 27
        const val CHECK = 28

        /** Canvas region 0..8 (row-major, 4 = centre). */
        const val REGION_BASE = 100
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }
    private val path = Path()

    override fun getIntrinsicWidth() = -1
    override fun getIntrinsicHeight() = -1

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height()).toFloat()
        if (size <= 0f) return
        canvas.save()
        canvas.translate(b.exactCenterX() - size / 2f, b.exactCenterY() - size / 2f)
        canvas.scale(size / 24f, size / 24f)
        drawGlyph(canvas)
        canvas.restore()
    }

    private fun line(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) = c.drawLine(x1, y1, x2, y2, paint)

    private fun chevron(c: Canvas, dir: Int) {
        path.reset()
        when (dir) {
            UP -> { path.moveTo(6f, 15f); path.lineTo(12f, 9f); path.lineTo(18f, 15f) }
            DOWN -> { path.moveTo(6f, 9f); path.lineTo(12f, 15f); path.lineTo(18f, 9f) }
            LEFT -> { path.moveTo(15f, 6f); path.lineTo(9f, 12f); path.lineTo(15f, 18f) }
            else -> { path.moveTo(9f, 6f); path.lineTo(15f, 12f); path.lineTo(9f, 18f) }
        }
        paint.strokeWidth = 2.4f
        c.drawPath(path, paint)
        paint.strokeWidth = 1.8f
    }

    private fun lock(c: Canvas, open: Boolean) {
        c.drawRoundRect(RectF(6f, 11f, 18f, 20f), 2f, 2f, paint)
        path.reset()
        if (open) {
            path.moveTo(8.5f, 11f); path.lineTo(8.5f, 8f)
            path.arcTo(RectF(8.5f, 4f, 15.5f, 11f), 180f, 180f); path.lineTo(15.5f, 6.5f)
        } else {
            path.moveTo(8.5f, 11f); path.lineTo(8.5f, 8f)
            path.arcTo(RectF(8.5f, 4f, 15.5f, 11f), 180f, 180f); path.lineTo(15.5f, 11f)
        }
        c.drawPath(path, paint)
        c.drawCircle(12f, 15.5f, 1.2f, fill)
    }

    private fun arrowHead(c: Canvas, x: Float, y: Float, dx: Float, dy: Float) {
        path.reset()
        path.moveTo(x - dy * 3f - dx * 3f, y + dx * 3f - dy * 3f)
        path.lineTo(x, y)
        path.lineTo(x + dy * 3f - dx * 3f, y - dx * 3f - dy * 3f)
        c.drawPath(path, paint)
    }

    private fun drawGlyph(c: Canvas) {
        if (glyph >= REGION_BASE) {
            val i = glyph - REGION_BASE
            c.drawRoundRect(RectF(4f, 4f, 20f, 20f), 2f, 2f, paint)
            val col = i % 3
            val row = i / 3
            val x = 5.5f + col * 5f
            val y = 5.5f + row * 5f
            c.drawRoundRect(RectF(x, y, x + 3f, y + 3f), 0.8f, 0.8f, fill)
            return
        }
        when (glyph) {
            UP, DOWN, LEFT, RIGHT -> chevron(c, glyph)
            LOCK -> lock(c, false)
            UNLOCK -> lock(c, true)
            DELETE -> {
                line(c, 5f, 7f, 19f, 7f)
                line(c, 10f, 4.5f, 14f, 4.5f)
                path.reset()
                path.moveTo(7f, 7f); path.lineTo(8f, 20f); path.lineTo(16f, 20f); path.lineTo(17f, 7f)
                c.drawPath(path, paint)
                line(c, 10.5f, 10.5f, 10.5f, 16.5f)
                line(c, 13.5f, 10.5f, 13.5f, 16.5f)
            }
            GROUP -> {
                c.drawRoundRect(RectF(4f, 4f, 13f, 13f), 1.5f, 1.5f, paint)
                c.drawRoundRect(RectF(11f, 11f, 20f, 20f), 1.5f, 1.5f, paint)
                c.drawRect(RectF(2.5f, 2.5f, 21.5f, 21.5f), Paint(paint).apply {
                    pathEffect = android.graphics.DashPathEffect(floatArrayOf(2f, 2f), 0f)
                    strokeWidth = 1f
                })
            }
            UNGROUP -> {
                c.drawRoundRect(RectF(3f, 3f, 11f, 11f), 1.5f, 1.5f, paint)
                c.drawRoundRect(RectF(13f, 13f, 21f, 21f), 1.5f, 1.5f, paint)
                line(c, 14f, 5f, 19f, 10f)
                line(c, 19f, 5f, 14f, 10f)
            }
            MATCH -> {
                c.drawRoundRect(RectF(3f, 6f, 10f, 13f), 1.5f, 1.5f, paint)
                c.drawRoundRect(RectF(14f, 6f, 21f, 13f), 1.5f, 1.5f, paint)
                line(c, 3f, 17f, 21f, 17f)
                line(c, 3f, 15.5f, 3f, 18.5f)
                line(c, 21f, 15.5f, 21f, 18.5f)
            }
            LAYER_UP, LAYER_DOWN -> {
                path.reset()
                path.moveTo(12f, 9f); path.lineTo(20f, 13f); path.lineTo(12f, 17f); path.lineTo(4f, 13f); path.close()
                c.drawPath(path, paint)
                path.reset()
                path.moveTo(4f, 16.5f); path.lineTo(12f, 20.5f); path.lineTo(20f, 16.5f)
                c.drawPath(path, paint)
                if (glyph == LAYER_UP) {
                    line(c, 12f, 2.5f, 12f, 7f)
                    arrowHead(c, 12f, 2.5f, 0f, -1f)
                } else {
                    line(c, 12f, 2.5f, 12f, 7f)
                    arrowHead(c, 12f, 7f, 0f, 1f)
                }
            }
            UNDO, REDO -> {
                c.save()
                if (glyph == REDO) c.scale(-1f, 1f, 12f, 12f)
                path.reset()
                path.moveTo(7f, 9f); path.lineTo(15f, 9f)
                path.arcTo(RectF(11f, 9f, 20f, 18f), -90f, 180f)
                path.lineTo(8f, 18f)
                c.drawPath(path, paint)
                arrowHead(c, 6.5f, 9f, -1f, 0f)
                c.restore()
            }
            MORE -> {
                c.drawCircle(6f, 12f, 1.8f, fill)
                c.drawCircle(12f, 12f, 1.8f, fill)
                c.drawCircle(18f, 12f, 1.8f, fill)
            }
            STICKER -> {
                path.reset()
                path.moveTo(4f, 4f); path.lineTo(20f, 4f); path.lineTo(20f, 14f); path.lineTo(14f, 20f); path.lineTo(4f, 20f); path.close()
                c.drawPath(path, paint)
                path.reset()
                path.moveTo(14f, 20f); path.lineTo(14f, 14f); path.lineTo(20f, 14f)
                c.drawPath(path, paint)
                c.drawCircle(9.5f, 10f, 1f, fill)
                c.drawCircle(14.5f, 10f, 1f, fill)
            }
            ARRANGE -> {
                line(c, 4f, 3f, 4f, 21f)
                c.drawRoundRect(RectF(7f, 6f, 19f, 10f), 1f, 1f, paint)
                c.drawRoundRect(RectF(7f, 14f, 14f, 18f), 1f, 1f, paint)
            }
            ALIGN_L -> { line(c, 4f, 3f, 4f, 21f); c.drawRoundRect(RectF(7f, 6f, 19f, 10f), 1f, 1f, paint); c.drawRoundRect(RectF(7f, 14f, 14f, 18f), 1f, 1f, paint) }
            ALIGN_R -> { line(c, 20f, 3f, 20f, 21f); c.drawRoundRect(RectF(5f, 6f, 17f, 10f), 1f, 1f, paint); c.drawRoundRect(RectF(10f, 14f, 17f, 18f), 1f, 1f, paint) }
            ALIGN_CH -> { line(c, 12f, 3f, 12f, 21f); c.drawRoundRect(RectF(5f, 6f, 19f, 10f), 1f, 1f, paint); c.drawRoundRect(RectF(8f, 14f, 16f, 18f), 1f, 1f, paint) }
            ALIGN_T -> { line(c, 3f, 4f, 21f, 4f); c.drawRoundRect(RectF(6f, 7f, 10f, 19f), 1f, 1f, paint); c.drawRoundRect(RectF(14f, 7f, 18f, 14f), 1f, 1f, paint) }
            ALIGN_B -> { line(c, 3f, 20f, 21f, 20f); c.drawRoundRect(RectF(6f, 5f, 10f, 17f), 1f, 1f, paint); c.drawRoundRect(RectF(14f, 10f, 18f, 17f), 1f, 1f, paint) }
            ALIGN_CV -> { line(c, 3f, 12f, 21f, 12f); c.drawRoundRect(RectF(6f, 5f, 10f, 19f), 1f, 1f, paint); c.drawRoundRect(RectF(14f, 8f, 18f, 16f), 1f, 1f, paint) }
            DIST_H -> {
                line(c, 3f, 4f, 3f, 20f); line(c, 21f, 4f, 21f, 20f)
                c.drawRoundRect(RectF(9f, 7f, 15f, 17f), 1f, 1f, paint)
            }
            DIST_V -> {
                line(c, 4f, 3f, 20f, 3f); line(c, 4f, 21f, 20f, 21f)
                c.drawRoundRect(RectF(7f, 9f, 17f, 15f), 1f, 1f, paint)
            }
            TIDY -> {
                for (r in 0..1) for (col in 0..1) {
                    val x = 4f + col * 9f
                    val y = 4f + r * 9f
                    c.drawRoundRect(RectF(x, y, x + 7f, y + 7f), 1.5f, 1.5f, paint)
                }
            }
            RESET_SIZE -> {
                c.drawRoundRect(RectF(8f, 8f, 16f, 16f), 1.5f, 1.5f, paint)
                line(c, 3f, 3f, 7f, 7f); arrowHead(c, 7f, 7f, 0.7f, 0.7f)
                line(c, 21f, 21f, 17f, 17f); arrowHead(c, 17f, 17f, -0.7f, -0.7f)
            }
            RESET_ROT -> {
                path.reset()
                path.addArc(RectF(5f, 5f, 19f, 19f), -60f, 300f)
                c.drawPath(path, paint)
                arrowHead(c, 15.5f, 6f, 0.8f, -0.3f)
                c.drawCircle(12f, 12f, 1.3f, fill)
            }
            CHECK -> {
                path.reset()
                path.moveTo(5f, 12.5f); path.lineTo(10f, 17.5f); path.lineTo(19f, 7f)
                paint.strokeWidth = 2.4f
                c.drawPath(path, paint)
                paint.strokeWidth = 1.8f
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        fill.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        fill.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
