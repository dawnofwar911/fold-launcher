package app.lawnchair.smartspace.glance

import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Fold Launcher: the 2-row Glance's countdown numerals ("3:02"), Pixel-calm.
 *
 * Every character is drawn in its own slot, and every digit's slot is as wide as the widest digit,
 * so the number never changes width as it counts (whether or not the font has tabular figures).
 * When the number changes, only the characters that changed roll: the old one drifts up and fades
 * while the new one rises into place from a little below, clipped to the line. The rest of the
 * text is not touched.
 */
internal object GlanceRollingDigits {

    /** Shared by one text's slots: how far through the roll they are (1 = settled). */
    class Roll {
        var fraction = 1f
    }

    /**
     * [text] with a slot per character. Characters that differ from [previous] at the same place
     * roll in with [roll]; when the lengths differ nothing rolls (the text is laid out afresh).
     */
    fun build(text: String, previous: String?, roll: Roll): CharSequence {
        val spannable = SpannableString(text)
        val rolling = previous != null && previous.length == text.length
        for (i in text.indices) {
            val old = if (rolling && previous!![i] != text[i]) previous[i] else null
            spannable.setSpan(SlotSpan(text[i], old, roll), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return spannable
    }

    private class SlotSpan(
        private val char: Char,
        private val old: Char?,
        private val roll: Roll,
    ) : ReplacementSpan() {

        private var digitWidthFor = -1f
        private var digitWidth = 0f

        private fun slotWidth(paint: Paint): Float {
            if (!char.isDigit()) return paint.measureText(char.toString())
            if (digitWidthFor != paint.textSize) {
                digitWidthFor = paint.textSize
                digitWidth = DIGITS.maxOf { paint.measureText(it.toString()) }
            }
            return digitWidth
        }

        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            if (fm != null) paint.getFontMetricsInt(fm)
            return ceil(slotWidth(paint)).toInt()
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint,
        ) {
            val slot = slotWidth(paint)
            val f = roll.fraction.coerceIn(0f, 1f)
            if (old == null || f >= 1f) {
                drawCentred(canvas, char, x, slot, y.toFloat(), paint)
                return
            }
            val distance = paint.textSize * ROLL_DISTANCE
            val alpha = paint.alpha
            canvas.save()
            // Only the line's own height: the rolling glyphs never spill onto the lines around it.
            canvas.clipRect(x - slot, top.toFloat(), x + slot * 2f, bottom.toFloat())
            paint.alpha = (alpha * (1f - f)).roundToInt()
            drawCentred(canvas, old, x, slot, y - distance * f, paint)
            paint.alpha = (alpha * f).roundToInt()
            drawCentred(canvas, char, x, slot, y + distance * (1f - f), paint)
            paint.alpha = alpha
            canvas.restore()
        }

        private fun drawCentred(canvas: Canvas, c: Char, x: Float, slot: Float, y: Float, paint: Paint) {
            val s = c.toString()
            canvas.drawText(s, x + (slot - paint.measureText(s)) / 2f, y, paint)
        }
    }

    private const val DIGITS = "0123456789"

    /** How far a rolling digit travels, as a share of the text size: a short, subtle roll. */
    private const val ROLL_DISTANCE = 0.32f
}
