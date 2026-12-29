package app.lawnchair.diy

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.views.BaseDragLayer
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Fold Launcher: DIY Home's floating joystick toolbar, like Good Lock's - a white circle you can
 * drag anywhere. Tapping it shows a set of buttons around it; tapping again switches set:
 *
 * - D-pad: nudges the selection one step (one sub-cell, ~3-4 dp at Free) per tap, repeating
 *   while held.
 * - Actions: Lock and Remove; with several items selected also Group / Ungroup and Match size.
 * - When the selection overlaps another item: layer up / down (hold for top / bottom).
 *
 * Only its circle and buttons take touches; the space between them reaches the home screen.
 */
@SuppressLint("ViewConstructor")
class FoldDiyJoystick(private val launcher: Launcher) : FrameLayout(launcher) {

    companion object {
        const val SET_NONE = 0
        const val SET_DPAD = 1
        const val SET_ACTIONS = 2
        private const val PREFS = "fold_diy_mode"
        private const val KEY_X = "joystick_x"
        private const val KEY_Y = "joystick_y"
    }

    private val dp = { v: Float -> Utilities.dpToPx(v) }
    private val radius = dp(66f)
    private val buttonSize = dp(44f)
    private val circleSize = dp(52f)
    private val size = 2 * (radius + buttonSize / 2) + dp(4f)
    private var set = SET_NONE
    private val handler = Handler(Looper.getMainLooper())

    private val circle = object : View(launcher) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val r = width / 2f
            p.style = Paint.Style.FILL
            p.color = 0x33000000
            canvas.drawCircle(r, r + dp(1.5f), r - dp(2f), p)
            p.color = Color.WHITE
            canvas.drawCircle(r, r, r - dp(3f), p)
            p.color = 0xFF5F6368.toInt()
            // four small marks hint at the controls
            val m = r * 0.42f
            for (i in 0 until 4) {
                val a = Math.toRadians(90.0 * i)
                canvas.drawCircle(r + (m * cos(a)).toFloat(), r + (m * sin(a)).toFloat(), dp(2.2f).toFloat(), p)
            }
        }
    }

    private class Btn(val view: ImageView, val angle: Float, val sets: Int)

    private val buttons = ArrayList<Btn>()
    private lateinit var lockBtn: ImageView
    private lateinit var groupBtn: ImageView
    private lateinit var matchBtn: ImageView
    private lateinit var layerUp: ImageView
    private lateinit var layerDown: ImageView

    init {
        clipChildren = false
        circle.contentDescription = launcher.getString(R.string.fold_diy_joystick)
        circle.isClickable = true
        addView(circle, LayoutParams(circleSize, circleSize))
        setupCircleTouch()

        dpad(FoldDiyIcons.UP, 270f, R.string.fold_diy_nudge_up, 0, -1)
        dpad(FoldDiyIcons.DOWN, 90f, R.string.fold_diy_nudge_down, 0, 1)
        dpad(FoldDiyIcons.LEFT, 180f, R.string.fold_diy_nudge_left, -1, 0)
        dpad(FoldDiyIcons.RIGHT, 0f, R.string.fold_diy_nudge_right, 1, 0)
        lockBtn = action(FoldDiyIcons.LOCK, 180f, R.string.fold_diy_lock) { FoldDiyOps.toggleLock(launcher) }
        action(FoldDiyIcons.DELETE, 270f, R.string.fold_diy_delete) { FoldDiyOps.remove(launcher) }
        groupBtn = action(FoldDiyIcons.GROUP, 315f, R.string.fold_diy_group) { FoldDiyOps.toggleGroup(launcher) }
        matchBtn = action(FoldDiyIcons.MATCH, 0f, R.string.fold_diy_match_size) { FoldDiyOps.matchSize(launcher) }
        layerUp = layerButton(FoldDiyIcons.LAYER_UP, 45f, R.string.fold_diy_layer_up, true)
        layerDown = layerButton(FoldDiyIcons.LAYER_DOWN, 135f, R.string.fold_diy_layer_down, false)
        layoutChildrenAround()
        update()
    }

    private fun makeButton(glyph: Int, desc: Int): ImageView = ImageView(launcher).apply {
        setImageDrawable(FoldDiyIcons(glyph, Color.WHITE))
        val pad = dp(10f)
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xF0303134.toInt())
        }
        elevation = dp(3f).toFloat()
        contentDescription = launcher.getString(desc)
        isClickable = true
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun dpad(glyph: Int, angle: Float, desc: Int, dx: Int, dy: Int) {
        val b = makeButton(glyph, desc)
        val repeat = object : Runnable {
            override fun run() {
                FoldDiyOps.nudge(launcher, dx, dy)
                handler.postDelayed(this, 70L)
            }
        }
        b.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    if (FoldDiySelection.isEmpty) hintSelect(v) else FoldDiyOps.nudge(launcher, dx, dy)
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    handler.postDelayed(repeat, 380L)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    handler.removeCallbacks(repeat)
                }
            }
            true
        }
        // Accessibility: a click nudges once
        b.setOnClickListener { FoldDiyOps.nudge(launcher, dx, dy) }
        addButton(b, angle, SET_DPAD)
    }

    private fun action(glyph: Int, angle: Float, desc: Int, onClick: () -> Unit): ImageView {
        val b = makeButton(glyph, desc)
        b.setOnClickListener {
            if (FoldDiySelection.isEmpty) hintSelect(it) else onClick()
            update()
        }
        addButton(b, angle, SET_ACTIONS)
        return b
    }

    private fun layerButton(glyph: Int, angle: Float, desc: Int, up: Boolean): ImageView {
        val b = makeButton(glyph, desc)
        b.setOnClickListener { FoldDiyOps.layer(launcher, up, false) }
        b.setOnLongClickListener {
            FoldDiyOps.layer(launcher, up, true)
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            true
        }
        addButton(b, angle, SET_DPAD or SET_ACTIONS)
        return b
    }

    private fun addButton(b: ImageView, angle: Float, sets: Int) {
        buttons += Btn(b, angle, sets)
        addView(b, LayoutParams(buttonSize, buttonSize))
    }

    private fun layoutChildrenAround() {
        val c = size / 2f
        (circle.layoutParams as LayoutParams).apply {
            leftMargin = (c - circleSize / 2f).roundToInt()
            topMargin = (c - circleSize / 2f).roundToInt()
        }
        for (b in buttons) {
            val a = Math.toRadians(b.angle.toDouble())
            (b.view.layoutParams as LayoutParams).apply {
                leftMargin = (c + radius * cos(a) - buttonSize / 2f).roundToInt()
                topMargin = (c + radius * sin(a) - buttonSize / 2f).roundToInt()
            }
        }
    }

    private fun hintSelect(anchor: View) {
        FoldDiyMode.hint(launcher, launcher.getString(R.string.fold_diy_select_first), anchor = anchor)
    }

    /** Shows the current set's buttons for the selection (multi-select and overlap extras). */
    fun update() {
        val n = FoldDiySelection.size
        val locked = FoldDiyOps.isLocked()
        lockBtn.setImageDrawable(FoldDiyIcons(if (locked) FoldDiyIcons.UNLOCK else FoldDiyIcons.LOCK, Color.WHITE))
        lockBtn.contentDescription = launcher.getString(if (locked) R.string.fold_diy_unlock else R.string.fold_diy_lock)
        val grouped = FoldDiyOps.isGrouped()
        groupBtn.setImageDrawable(FoldDiyIcons(if (grouped) FoldDiyIcons.UNGROUP else FoldDiyIcons.GROUP, Color.WHITE))
        groupBtn.contentDescription = launcher.getString(if (grouped) R.string.fold_diy_ungroup else R.string.fold_diy_group)
        val overlap = n > 0 && FoldDiyOps.overlapsOthers()
        for (b in buttons) {
            var show = set != SET_NONE && (b.sets and set) != 0
            if (b.view === groupBtn || b.view === matchBtn) show = show && n > 1
            if (b.view === layerUp || b.view === layerDown) show = show && overlap
            b.view.visibility = if (show) View.VISIBLE else View.GONE
            b.view.alpha = if (n == 0) 0.5f else 1f
        }
    }

    private fun cycle() {
        set = when (set) {
            SET_NONE -> SET_DPAD
            SET_DPAD -> SET_ACTIONS
            else -> SET_NONE
        }
        update()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupCircleTouch() {
        val slop = ViewConfiguration.get(launcher).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        circle.setOnTouchListener { _, ev ->
            val lp = layoutParams as? BaseDragLayer.LayoutParams ?: return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && hypot(dx, dy) > slop) dragging = true
                    if (dragging) {
                        moveTo(startX + dx.roundToInt(), startY + dy.roundToInt())
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        savePosition()
                    } else {
                        circle.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        cycle()
                    }
                }
            }
            true
        }
        circle.setOnClickListener { cycle() }
    }

    private fun moveTo(x: Int, y: Int) {
        val lp = layoutParams as? BaseDragLayer.LayoutParams ?: return
        val parent = parent as? View ?: return
        val half = size / 2
        val c = circleSize / 2
        // the circle stays on screen; the ring may hang off the edge
        // Fold: the circle stays below the Glance rows (the Glance stays visible in DIY Home)
        val minY = maxOf(-half + c, glanceBottom() - half + c)
        lp.x = x.coerceIn(-half + c, parent.width - half - c)
        lp.y = y.coerceIn(minOf(minY, parent.height - half - c), parent.height - half - c)
        requestLayout()
    }

    /** The bottom of the Glance rows on the current page, in drag layer pixels (0 without). */
    private fun glanceBottom(): Int {
        val ws = launcher.workspace ?: return 0
        val cl = ws.getChildAt(ws.currentPage) as? com.android.launcher3.CellLayout ?: return 0
        val rows = cl.foldReservedRows
        if (rows <= 0) return 0
        val r = android.graphics.Rect()
        cl.cellToRect(0, 0, cl.countX, rows.coerceAtMost(cl.countY), r)
        val p = floatArrayOf(0f, r.bottom.toFloat())
        launcher.dragLayer.getDescendantCoordRelativeToSelf(cl, p)
        return p[1].toInt()
    }

    private fun savePosition() {
        val parent = parent as? View ?: return
        val lp = layoutParams as? BaseDragLayer.LayoutParams ?: return
        if (parent.width <= 0 || parent.height <= 0) return
        launcher.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_X, (lp.x + size / 2f) / parent.width)
            .putFloat(KEY_Y, (lp.y + size / 2f) / parent.height)
            .apply()
    }

    /** Adds the joystick to the drag layer where it was last left (bottom right by default). */
    fun attach() {
        val dl = launcher.dragLayer
        val lp = BaseDragLayer.LayoutParams(size, size)
        lp.customPosition = true
        layoutParams = lp
        dl.addView(this)
        dl.post {
            val prefs = launcher.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val fx = prefs.getFloat(KEY_X, 0.80f)
            val fy = prefs.getFloat(KEY_Y, 0.66f)
            moveTo((fx * dl.width - size / 2f).roundToInt(), (fy * dl.height - size / 2f).roundToInt())
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
    }
}
