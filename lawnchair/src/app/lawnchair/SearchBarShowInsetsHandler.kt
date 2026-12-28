package app.lawnchair

import android.graphics.Insets
import android.os.Build
import android.view.WindowInsetsAnimationControlListener
import android.view.WindowInsetsAnimationController
import androidx.annotation.RequiresApi
import com.android.launcher3.anim.AnimatedFloat

@RequiresApi(Build.VERSION_CODES.R)
class SearchBarShowInsetsHandler(private val shiftRange: Float) : WindowInsetsAnimationControlListener {

    val progress = AnimatedFloat(this::updateInsets)
    private var animationController: WindowInsetsAnimationController? = null

    /** Fold: true once the system handed over control of the IME for this transition. */
    var wasControlled = false
        private set

    override fun onReady(controller: WindowInsetsAnimationController, types: Int) {
        animationController = controller
        wasControlled = true
        // Catch up with progress made before the IME was ready
        updateInsets()
    }

    override fun onFinished(controller: WindowInsetsAnimationController) {
        animationController = null
    }

    override fun onCancelled(controller: WindowInsetsAnimationController?) {
        animationController = null
    }

    private fun updateInsets() {
        val controller = animationController ?: return
        val shownBottomInset = controller.shownStateInsets.bottom
        val hiddenBottomInset = controller.hiddenStateInsets.bottom
        // Fold: spread the keyboard over the whole transition (progress 0..1 maps to hidden..shown)
        // so it rises with the drawer instead of racing to full height in the first ~third of the
        // swipe. shiftRange is kept for the old behaviour's signature.
        val targetBottomInset = (hiddenBottomInset + progress.value * (shownBottomInset - hiddenBottomInset)).toInt()
        val bottomInset = targetBottomInset.coerceIn(hiddenBottomInset, shownBottomInset)
        controller.setInsetsAndAlpha(
            Insets.of(0, 0, 0, bottomInset),
            1f,
            progress.value,
        )
    }

    fun onAnimationEnd() {
        animationController?.finish(progress.value >= 0.5f)
    }
}
