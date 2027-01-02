/*
 * Copyright (C) 2027 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.util

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import app.lawnchair.preferences.FoldDevice
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Origami: whether the hardware folds, from every signal the system gives an app, so a real
 * foldable is never taken for a phone (that would hide every fold option, FoldDevice).
 *
 * Before 2 Jan 2027 the only check was the hinge angle system feature, and Launcher3's device
 * type only learned the inner screen's size from it; a foldable that doesn't declare that
 * feature (or whose inner screen wasn't seen yet) looked like a phone. Now any one of these says
 * it folds:
 * - the hinge angle system feature ([PackageManager.FEATURE_SENSOR_HINGE_ANGLE]);
 * - a hinge angle sensor ([Sensor.TYPE_HINGE_ANGLE]), which some phones have without the feature;
 * - a device state with a foldable property (DeviceStateManager, Android 15 and up);
 * - a folding feature seen by Jetpack WindowManager (Settings on the unfolded screen, [noteFoldingFeature]);
 * - the default display seen at a phone size and at a tablet size with a different shape
 *   ([noteDisplaySize]: two panels, not a resolution or display size change).
 *
 * Once it folds it always does: the reason is kept in device protected storage (read before the
 * user unlocks, not backed up) and is never cleared, so one missed signal later can't downgrade it.
 * Each decision is logged under [TAG].
 */
object FoldHardware {
    const val TAG = "FoldDevice"

    private const val PREFS = "origami_fold_hardware"
    private const val KEY_FOLDS = "folds_reason"
    private const val KEY_SIZES = "display_sizes"
    private const val MAX_SIZES = 4

    /** What one check of the system found (pure, so the rule can be tested). */
    data class Signals(
        val remembered: String? = null,
        val hingeFeature: Boolean = false,
        val hingeSensor: Boolean = false,
        val foldableDeviceState: Boolean = false,
    )

    /** Why it folds (the first signal that says so), or null when nothing does. */
    @JvmStatic
    fun reasonOf(s: Signals): String? = when {
        s.remembered != null -> "seen before (${s.remembered})"
        s.hingeFeature -> "hinge feature"
        s.hingeSensor -> "hinge sensor"
        s.foldableDeviceState -> "device state"
        else -> null
    }

    /** One size of the default display, in pixels (either way round) and its smallest width in dp. */
    data class DisplaySize(val widthPx: Int, val heightPx: Int, val smallestDp: Int) {
        val ratio: Float get() = min(widthPx, heightPx).toFloat() / max(widthPx, heightPx)
        fun key() = "${min(widthPx, heightPx)},${max(widthPx, heightPx)},$smallestDp"
    }

    /**
     * Two panels: one size is phone sized (under 600 dp) and another is tablet sized, with a
     * different shape. The same panel at another resolution or display size keeps its shape.
     */
    @JvmStatic
    fun twoPanels(sizes: Collection<DisplaySize>): Boolean = sizes.any { a ->
        a.smallestDp < 600 && sizes.any { b -> b.smallestDp >= 600 && abs(a.ratio - b.ratio) > 0.05f }
    }

    @Volatile private var known: Boolean? = null
    @Volatile private var lastSize: String? = null

    /** Whether the hardware folds (cached; a later [noteFoldingFeature] or [noteDisplaySize] can only turn it on). */
    @JvmStatic
    fun isFoldable(context: Context): Boolean {
        known?.let { return it }
        synchronized(this) {
            known?.let { return it }
            val signals = runCatching { read(context) }.getOrElse {
                Log.w(TAG, "can't read the fold signals", it)
                Signals()
            }
            val reason = reasonOf(signals)
            Log.d(TAG, "folds=${reason != null} (${reason ?: "no signal"}; $signals, ${Build.MANUFACTURER} ${Build.MODEL})")
            if (reason != null) remember(context, reason) else known = false
            return reason != null
        }
    }

    /** Jetpack WindowManager reported a folding feature (only a foldable has one). */
    @JvmStatic
    fun noteFoldingFeature(context: Context) {
        if (known == true) return
        remember(context, "folding feature")
    }

    /** The default display has this size now; two panels' sizes mean it folds ([twoPanels]). */
    @JvmStatic
    fun noteDisplaySize(context: Context, size: DisplaySize) {
        if (known == true || size.widthPx <= 0 || size.heightPx <= 0 || size.key() == lastSize) return
        lastSize = size.key()
        runCatching {
            val sp = prefs(context)
            val saved = sp.getString(KEY_SIZES, null).orEmpty().split(";").mapNotNull { parse(it) }
            val sizes = (listOf(size) + saved.filterNot { it.key() == size.key() }).take(MAX_SIZES)
            val text = sizes.joinToString(";") { it.key() }
            if (text != sp.getString(KEY_SIZES, null)) sp.edit().putString(KEY_SIZES, text).apply()
            if (twoPanels(sizes)) remember(context, "two display sizes ${sizes.joinToString(" ") { it.key() }}")
        }.onFailure { Log.w(TAG, "can't keep the display size", it) }
    }

    private fun remember(context: Context, reason: String) {
        synchronized(this) {
            val was = known
            known = true
            runCatching {
                val sp = prefs(context)
                if (sp.getString(KEY_FOLDS, null) == null) sp.edit().putString(KEY_FOLDS, reason).apply()
            }.onFailure { Log.w(TAG, "can't keep that it folds", it) }
            if (was != true) Log.d(TAG, "folds=true ($reason)")
        }
        // Outside the lock: FoldDevice's listeners re-read it
        FoldDevice.onHardwareFolds()
    }

    private fun read(context: Context): Signals {
        val remembered = runCatching { prefs(context).getString(KEY_FOLDS, null) }.getOrNull()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Signals(remembered = remembered)
        return Signals(
            remembered = remembered,
            hingeFeature = hingeFeature(context),
            hingeSensor = hingeSensor(context),
            foldableDeviceState = foldableDeviceState(context),
        )
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun hingeFeature(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)

    @RequiresApi(Build.VERSION_CODES.R)
    private fun hingeSensor(context: Context): Boolean = try {
        context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_HINGE_ANGLE) != null
    } catch (t: RuntimeException) {
        false
    }

    /**
     * Android 15+: a device state with a PROPERTY_FOLDABLE_* property (fold in closed, half open,
     * open, or the outer/inner display being primary). Read by reflection so an older SDK or a
     * vendor that hides it just answers false.
     */
    private fun foldableDeviceState(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        return runCatching {
            val managerClass = Class.forName("android.hardware.devicestate.DeviceStateManager")
            val stateClass = Class.forName("android.hardware.devicestate.DeviceState")
            val manager = context.getSystemService("device_state") ?: return false
            val states = managerClass.getMethod("getSupportedDeviceStates").invoke(manager) as? List<*> ?: return false
            val props = stateClass.fields
                .filter { it.name.startsWith("PROPERTY_FOLDABLE_") && it.type == Int::class.javaPrimitiveType }
                .map { it.getInt(null) }
            val hasProperty = stateClass.getMethod("hasProperty", Int::class.javaPrimitiveType)
            states.any { state -> props.any { p -> hasProperty.invoke(state, p) == true } }
        }.getOrElse {
            Log.d(TAG, "device states unavailable: $it")
            false
        }
    }

    private fun parse(text: String): DisplaySize? {
        val v = text.split(",").map { it.toIntOrNull() ?: return null }
        return if (v.size == 3 && v[0] > 0 && v[1] > 0) DisplaySize(v[0], v[1], v[2]) else null
    }

    private fun prefs(context: Context) = (context.applicationContext ?: context)
        .createDeviceProtectedStorageContext()
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
