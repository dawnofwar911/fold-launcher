package app.lawnchair.smartspace.provider

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.service.notification.StatusBarNotification
import app.lawnchair.NotificationManager
import app.lawnchair.smartspace.glance.GlanceNotices
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Fold Launcher: a boarding pass, ticket or other pass that Google Wallet (or Samsung Wallet)
 * puts in a notification near the time you need it. "Boarding pass · BA 31"; tap opens the pass.
 *
 * Shown for as long as the notification is there. Reads the launcher's notification listener,
 * like [TimerProvider]; without notification access it simply shows nothing.
 */
class WalletPassProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_wallet_passes,
        { smartspaceWalletPasses },
    ) {

    private val passIcon = Icon.createWithResource(context, R.drawable.ic_smartspace_pass)
    private val flightIcon = Icon.createWithResource(context, R.drawable.ic_smartspace_flight)
    private val notificationManager = NotificationManager.INSTANCE.get(context)

    override val internalTargets: Flow<List<SmartspaceTarget>> = notificationManager.notifications
        .map { sbns -> sbns.mapNotNull { toTarget(it) }.sortedByDescending { it.score }.take(MAX_CARDS) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    private fun toTarget(sbn: StatusBarNotification): SmartspaceTarget? {
        if (sbn.packageName !in GlanceNotices.WALLET_PACKAGES) return null
        val n = sbn.notification ?: return null
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = (
            n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: n.extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()
        val all = "$title $body"
        val kind = GlanceNotices.passKind(sbn.packageName, all) ?: return null
        val (cardTitle, score) = when (kind) {
            GlanceNotices.PassKind.BOARDING_PASS -> {
                val code = GlanceNotices.flightCodeIn(all)
                (
                    code?.let { context.getString(R.string.smartspace_boarding_pass_for, it) }
                        ?: context.getString(R.string.smartspace_boarding_pass)
                    ) to GlanceNotices.SCORE_BOARDING_PASS
            }
            GlanceNotices.PassKind.TICKET -> labelled(R.string.smartspace_ticket, title) to GlanceNotices.SCORE_OTHER_PASS
            GlanceNotices.PassKind.PASS -> labelled(R.string.smartspace_pass, title) to GlanceNotices.SCORE_OTHER_PASS
        }
        // The notification's own words (gate, seat, venue) go underneath, unless they only repeat the title.
        val subtitle = listOf(title, body)
            .filter { it.isNotEmpty() && !cardTitle.contains(it, ignoreCase = true) }
            .joinToString(" · ")
            .take(MAX_SUBTITLE)
            .ifEmpty { null }
        return passTarget(sbn.key, kind, cardTitle, subtitle, score, n.contentIntent)
    }

    override fun sample(now: Long): List<SmartspaceTarget> = listOf(
        passTarget(
            "sample",
            GlanceNotices.PassKind.BOARDING_PASS,
            context.getString(R.string.smartspace_boarding_pass_for, "BA 31"),
            context.getString(R.string.smartspace_sample_boarding_details),
            GlanceNotices.SCORE_BOARDING_PASS,
            null,
        ),
    )

    private fun passTarget(
        key: String,
        kind: GlanceNotices.PassKind,
        cardTitle: String,
        subtitle: String?,
        score: Float,
        contentIntent: android.app.PendingIntent?,
    ): SmartspaceTarget {
        return SmartspaceTarget(
            id = "walletPass-$key",
            headerAction = SmartspaceAction(
                id = "walletPassAction-$key",
                icon = if (kind == GlanceNotices.PassKind.BOARDING_PASS) flightIcon else passIcon,
                title = cardTitle,
                subtitle = subtitle,
                pendingIntent = contentIntent,
            ),
            score = score,
            featureType = if (kind == GlanceNotices.PassKind.BOARDING_PASS) {
                SmartspaceTarget.FeatureType.FEATURE_FLIGHT
            } else {
                SmartspaceTarget.FeatureType.FEATURE_LOYALTY_CARD
            },
        )
    }

    /** "Ticket · Coldplay" or just "Ticket" when the title adds nothing. */
    private fun labelled(kindRes: Int, title: String): String {
        val kind = context.getString(kindRes)
        val name = title.take(MAX_LABEL)
        return if (name.isEmpty() || name.equals(kind, ignoreCase = true)) kind else "$kind · $name"
    }

    private companion object {
        const val MAX_CARDS = 2
        const val MAX_LABEL = 30
        const val MAX_SUBTITLE = 60
    }
}
