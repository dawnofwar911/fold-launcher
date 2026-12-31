package app.lawnchair.foldmotion

import java.util.Locale
import kotlin.math.abs

/**
 * A view's transform as the unfold sees it, for the end-of-run rest check. [hardwareLayer] is a
 * layer the unfold gave it, [highFrameRate] a high refresh-rate vote it made for it. Pure.
 */
data class UnfoldPose(
    val rotation: Float = 0f,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val hardwareLayer: Boolean = false,
    val highFrameRate: Boolean = false,
)

/**
 * The unfold's "back at rest" rules, pure so they are unit-tested:
 * - the rest translation of a launcher item is the sum of the parts Launcher's own
 *   MultiTranslateDelegate holds (reorder, widget centring, dock adjustment...), never a value
 *   saved when the run started (that one can be a stale mid-animation or pre-relayout value);
 * - a view is at rest when every property is within a small tolerance of its rest value, and
 *   the check names each one that isn't (view, property, value, rest) for fold.log.
 */
object UnfoldRest {
    const val EPS_DEG = 0.05f
    const val EPS_SCALE = 0.002f
    const val EPS_PX = 0.5f

    /** At most this many off-rest entries are written on one log line. */
    const val MAX_LISTED = 16

    /** Launcher's own translation for an item: the sum of its delegate's parts (NaN parts skipped). */
    fun translationRest(parts: FloatArray): Float {
        var sum = 0f
        for (p in parts) if (!p.isNaN()) sum += p
        return sum
    }

    /** Each property of [now] that is not at [rest], as "name property=value (rest value)". */
    fun deviations(name: String, now: UnfoldPose, rest: UnfoldPose): List<String> {
        val out = ArrayList<String>(0)
        fun check(prop: String, v: Float, r: Float, eps: Float) {
            if (v.isNaN() || r.isNaN() || abs(v - r) > eps) out += "$name $prop=${fmt(v)} (rest ${fmt(r)})"
        }
        check("rotation", now.rotation, rest.rotation, EPS_DEG)
        check("rotationX", now.rotationX, rest.rotationX, EPS_DEG)
        check("rotationY", now.rotationY, rest.rotationY, EPS_DEG)
        check("scaleX", now.scaleX, rest.scaleX, EPS_SCALE)
        check("scaleY", now.scaleY, rest.scaleY, EPS_SCALE)
        check("translationX", now.translationX, rest.translationX, EPS_PX)
        check("translationY", now.translationY, rest.translationY, EPS_PX)
        if (now.hardwareLayer && !rest.hardwareLayer) out += "$name layer=hardware (rest none)"
        if (now.highFrameRate && !rest.highFrameRate) out += "$name frameRate=high (rest as before)"
        return out
    }

    /** The fold.log line for one check: all at rest, or the views and properties that aren't. */
    fun summary(stage: String, checked: Int, deviations: List<String>, max: Int = MAX_LISTED): String {
        if (deviations.isEmpty()) return "unfold rest check ($stage): all $checked views at rest"
        val shown = deviations.take(max.coerceAtLeast(1)).joinToString("; ")
        val more = deviations.size - minOf(deviations.size, max.coerceAtLeast(1))
        return "unfold rest check ($stage): ${deviations.size} off rest across $checked views: $shown" +
            (if (more > 0) " (+$more more)" else "")
    }

    /** Whether a view's bounds changed in a layout pass (a relayout mid-run snaps to rest). */
    fun boundsChanged(
        left: Int, top: Int, right: Int, bottom: Int,
        oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int,
    ): Boolean = left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom

    private fun fmt(v: Float): String = if (v.isNaN()) "NaN" else String.format(Locale.ROOT, "%.2f", v)
}
