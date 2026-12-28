package app.lawnchair.smartspace.provider

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Icon
import android.service.notification.StatusBarNotification
import app.lawnchair.NotificationManager
import app.lawnchair.smartspace.glance.GlanceNotices
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Fold Launcher: parcels on At a Glance, from delivery apps' notifications.
 * "Parcel arriving today · DPD" while one is out for delivery; "Parcel delivered · Evri" for
 * two hours after it lands. Tap opens the app's own notification.
 *
 * Reads the launcher's notification listener, like [TimerProvider]; without notification
 * access it simply shows nothing.
 */
class ParcelProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_parcels,
        { smartspaceParcels },
    ) {

    private val icon = Icon.createWithResource(context, R.drawable.ic_smartspace_parcel)
    private val notificationManager = NotificationManager.INSTANCE.get(context)

    private data class Parcel(
        val key: String,
        val carrier: String,
        val state: GlanceNotices.ParcelState,
        val expiresAt: Long,
        val contentIntent: PendingIntent?,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> = notificationManager.notifications
        .map { sbns -> sbns.mapNotNull { parse(it) } }
        .distinctUntilChanged()
        .flatMapLatest { parcels -> expiring(parcels) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    /** Re-emits as each card's time runs out, so a delivered parcel goes after two hours. */
    private fun expiring(parcels: List<Parcel>): Flow<List<SmartspaceTarget>> = flow {
        while (true) {
            val now = System.currentTimeMillis()
            val live = parcels.filter { it.expiresAt > now }
            emit(buildTargets(live))
            val next = live.minOfOrNull { it.expiresAt } ?: return@flow
            delay(next - now + 50)
        }
    }

    private fun parse(sbn: StatusBarNotification): Parcel? {
        val carrier = GlanceNotices.PARCEL_APPS[sbn.packageName] ?: return null
        val n = sbn.notification ?: return null
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        val text = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT)
            .mapNotNull { n.extras.getCharSequence(it)?.toString() }
            .joinToString(" ")
        val state = GlanceNotices.parcelState(text) ?: return null
        val posted = sbn.postTime
        val expiresAt = when (state) {
            GlanceNotices.ParcelState.DELIVERED -> posted + GlanceNotices.DELIVERED_SHOWN_MS
            GlanceNotices.ParcelState.ARRIVING_TODAY -> endOfDay(posted)
        }
        return Parcel(sbn.key, carrier, state, expiresAt, n.contentIntent)
    }

    private fun buildTargets(parcels: List<Parcel>): List<SmartspaceTarget> {
        val arriving = parcels.filter { it.state == GlanceNotices.ParcelState.ARRIVING_TODAY }
        val delivered = parcels.filter { it.state == GlanceNotices.ParcelState.DELIVERED }
        return listOfNotNull(
            card(arriving, GlanceNotices.SCORE_PARCEL_TODAY, R.string.smartspace_parcel_today, R.plurals.smartspace_parcels_today),
            card(delivered, GlanceNotices.SCORE_PARCEL_DELIVERED, R.string.smartspace_parcel_delivered, R.plurals.smartspace_parcels_delivered),
        )
    }

    /** One card per state: "Parcel arriving today · DPD", or "2 parcels arriving today" with the carriers below. */
    private fun card(parcels: List<Parcel>, score: Float, oneRes: Int, manyRes: Int): SmartspaceTarget? {
        val first = parcels.firstOrNull() ?: return null
        val carriers = parcels.map { it.carrier }.distinct()
        val (title, subtitle) = if (parcels.size == 1) {
            context.getString(oneRes, first.carrier) to null
        } else {
            context.resources.getQuantityString(manyRes, parcels.size, parcels.size) to carriers.joinToString(" · ")
        }
        val tag = if (first.state == GlanceNotices.ParcelState.DELIVERED) "delivered" else "today"
        return SmartspaceTarget(
            id = "parcel-$tag",
            headerAction = SmartspaceAction(
                id = "parcelAction-$tag-${first.key}",
                icon = icon,
                title = title,
                subtitle = subtitle,
                pendingIntent = first.contentIntent,
            ),
            score = score,
            featureType = SmartspaceTarget.FeatureType.FEATURE_PACKAGE_TRACKING,
        )
    }

    override fun sample(now: Long): List<SmartspaceTarget> = listOfNotNull(
        card(
            listOf(Parcel("sample", "DPD", GlanceNotices.ParcelState.ARRIVING_TODAY, now + 60_000L, null)),
            GlanceNotices.SCORE_PARCEL_TODAY,
            R.string.smartspace_parcel_today,
            R.plurals.smartspace_parcels_today,
        ),
    )

    private fun endOfDay(time: Long): Long = Calendar.getInstance().run {
        timeInMillis = time
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59)
        timeInMillis
    }
}
