package app.lawnchair.smartspace.provider

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import app.lawnchair.BlankActivity
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.PermissionRequestActivity
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.util.broadcastReceiverFlow
import com.android.launcher3.R
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.runningFold

/**
 * Fold Launcher: earbud / headphone battery on At a Glance for a minute after they connect.
 * "Pixel Buds · 80%" (or "· Connected" until the buds report a level).
 *
 * Listens for Bluetooth audio (A2DP, headset, LE Audio) connections and the system's
 * battery-level broadcast. Needs the Nearby devices permission (BLUETOOTH_CONNECT) on Android 12+,
 * so it is off until turned on, and then asks for it through the usual setup card.
 */
class HeadphoneBatteryProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_headphone_battery,
        { smartspaceHeadphoneBattery },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_headphones)

    private data class Connected(
        val address: String,
        val name: String,
        val connectedAt: Long,
        /** 0-100, or -1 while unknown. */
        val level: Int,
    )

    private val filter = IntentFilter().apply {
        addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        addAction(ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED)
        addAction(ACTION_BATTERY_LEVEL_CHANGED)
    }

    // A getter, so a restart after the permission is granted starts listening.
    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>>
        get() = if (!hasPermission()) {
            flowOf(emptyList())
        } else {
            broadcastReceiverFlow(context, filter)
                .runningFold(null as Connected?) { current, intent -> reduce(current, intent) }
                .distinctUntilChanged()
                .flatMapLatest { connected -> showFor(connected) }
        }

    private fun reduce(current: Connected?, intent: Intent): Connected? {
        @Suppress("DEPRECATION")
        val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return current
        val address = runCatching { device.address }.getOrNull() ?: return current
        return when (intent.action) {
            ACTION_BATTERY_LEVEL_CHANGED -> {
                val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                if (current != null && current.address == address && level in 0..100) current.copy(level = level) else current
            }
            else -> when (intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)) {
                BluetoothProfile.STATE_CONNECTED ->
                    // A2DP and headset both report the same buds; keep the first connection time.
                    if (current != null && current.address == address) {
                        current.copy(level = current.level.takeIf { it >= 0 } ?: batteryLevelOf(device))
                    } else {
                        Connected(address, nameOf(device), System.currentTimeMillis(), batteryLevelOf(device))
                    }
                BluetoothProfile.STATE_DISCONNECTED -> if (current?.address == address) null else current
                else -> current
            }
        }
    }

    private fun showFor(connected: Connected?): Flow<List<SmartspaceTarget>> = flow {
        if (connected == null) {
            emit(emptyList())
            return@flow
        }
        val left = connected.connectedAt + SHOWN_MS - System.currentTimeMillis()
        if (left <= 0) {
            emit(emptyList())
            return@flow
        }
        emit(listOf(buildTarget(connected)))
        delay(left)
        emit(emptyList())
    }

    private fun buildTarget(connected: Connected): SmartspaceTarget {
        val state = if (connected.level >= 0) {
            context.getString(R.string.n_percent, connected.level)
        } else {
            context.getString(R.string.smartspace_headphones_connected)
        }
        return SmartspaceTarget(
            id = "headphones-${connected.address}",
            headerAction = SmartspaceAction(
                id = "headphonesAction-${connected.address}",
                icon = icon,
                title = context.getString(R.string.smartspace_headphones_battery, connected.name, state),
                intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ),
            score = SCORE,
            featureType = SmartspaceTarget.FeatureType.FEATURE_PAIRED_DEVICE_STATE,
            // Fold: 2-row Glance: the earbuds above, the charge in big numerals with its level as a track
            bold = GlanceBold.Info(
                eyebrow = connected.name,
                headline = state,
                support = null,
                progress = connected.level.takeIf { it >= 0 }?.let { it / 100f },
                numeric = connected.level >= 0,
            ),
        )
    }

    override fun sample(now: Long): List<SmartspaceTarget> =
        listOf(buildTarget(Connected("sample", context.getString(R.string.smartspace_sample_buds), now, 80)))

    private fun nameOf(device: BluetoothDevice): String = try {
        val alias = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) device.alias else null
        (alias ?: device.name)?.takeIf { it.isNotBlank() } ?: context.getString(R.string.smartspace_headphones)
    } catch (e: SecurityException) {
        context.getString(R.string.smartspace_headphones)
    }

    /** BluetoothDevice.getBatteryLevel() is hidden; read it reflectively and fall back to the broadcast. */
    private fun batteryLevelOf(device: BluetoothDevice): Int = runCatching {
        val level = BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(device) as Int
        level.takeIf { it in 0..100 } ?: -1
    }.onFailure { Log.d(TAG, "getBatteryLevel unavailable: ${it.javaClass.simpleName}") }
        .getOrDefault(-1)

    private fun hasPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    override suspend fun requiresSetup(): Boolean = !hasPermission()

    override suspend fun startSetup(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        // Fold: ask with the system dialog and wait for the answer. Sending people to app settings
        // returned at once, so the source saw "not granted" and switched itself off; and on
        // Android 17 the Nearby devices switch can already read "Allowed" (for local network)
        // while Bluetooth access was never granted.
        BlankActivity.startBlankActivityForResult(
            activity,
            PermissionRequestActivity.intent(activity, Manifest.permission.BLUETOOTH_CONNECT),
        )
    }

    companion object {
        private const val TAG = "HeadphoneBattery"

        /** Above calendar events, below a flight about to leave (9.8). */
        const val SCORE = 8f
        const val SHOWN_MS = 60_000L

        // Hidden/newer constants, spelled out so they compile on every SDK level we support.
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
        const val ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED = "android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED"
    }
}
