package app.lawnchair.foldmotion

/**
 * Closing the widget resize frame exactly once (see ResizeFrameCloseTest).
 *
 * 1 Jan 2027 19:38 (Alex, builds 520/523, either screen): resize a widget, then touch it again to
 * resize more -> home crashed (StackOverflowError) and One UI asked for the home app again. The
 * 11:45 auto-close (7a1ba11) closes the frame when its window is hidden. But removing the frame
 * from the drag layer is itself a detach, and Android calls onWindowVisibilityChanged(GONE) on a
 * view while it is being detached, before it leaves its parent. The frame was still "open" then
 * (AbstractFloatingView.close clears mIsOpen only after handleClose returns), so it closed again,
 * removed itself again (still a child, so found again), detached again... until the stack ran out:
 *
 *   foldOnDragLayerDown -> foldClose -> close -> handleClose -> removeView
 *     -> dispatchDetachedFromWindow -> onWindowVisibilityChanged -> foldClose -> close -> ...
 *
 * Every close of the frame went that way, whichever screen or layout it was on. Now a close that
 * starts while one is running is ignored, and a frame being detached never closes itself again.
 */
class ResizeFrameClose {

    /** True while the frame's close is running (handleClose). */
    var closing: Boolean = false
        private set

    /** How many nested closes were ignored (for the log; 0 in normal use). */
    var ignored: Int = 0
        private set

    /**
     * Call at the start of handleClose. True: run the close, then call [end]. False: a close is
     * already running (this call came from inside it); do nothing.
     */
    fun begin(): Boolean {
        if (closing) {
            ignored++
            return false
        }
        closing = true
        return true
    }

    /** Call when the close has finished (in a finally). */
    fun end() {
        closing = false
    }

    /**
     * Whether a hidden window should close the frame: only an open frame still attached, and
     * never during its own close (its removal hides its window too).
     */
    fun closeOnWindowHidden(visible: Boolean, open: Boolean, attached: Boolean): Boolean =
        !visible && open && attached && !closing

    /** Whether an auto-close (touch outside, idle, widget view replaced) should run now. */
    fun shouldAutoClose(open: Boolean): Boolean = open && !closing
}
