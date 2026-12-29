package app.lawnchair.smartspace.provider

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.service.notification.StatusBarNotification
import android.util.Log
import app.lawnchair.NotificationManager
import app.lawnchair.smartspace.glance.GlanceBold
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
 * Only real passes: offers and marketing from either Wallet are skipped (see
 * [GlanceNotices.classifyWallet]; decisions are logged under FoldGlance). The header names the
 * Wallet the pass came from.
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

    /** Last decision logged per notification, so a re-posted notification isn't logged again. */
    private val logged = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun toTarget(sbn: StatusBarNotification): SmartspaceTarget? {
        val appName = GlanceNotices.walletAppName(sbn.packageName) ?: return null
        val n = sbn.notification ?: return null
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = (
            n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: n.extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()
        val notice = GlanceNotices.WalletNotice(
            packageName = sbn.packageName,
            title = title,
            text = body,
            category = n.category,
            channelId = n.channelId,
            ongoing = (n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_NO_CLEAR)) != 0,
        )
        val decision = GlanceNotices.classifyWallet(notice)
        logDecision(sbn, notice, decision)
        val kind = decision.kind ?: return null
        val all = "$title $body"
        // The pass's own name (the event, the airline, the card) is the headline; never a bare "Pass".
        val (headline, score) = when (kind) {
            GlanceNotices.PassKind.BOARDING_PASS -> {
                val code = GlanceNotices.flightCodeIn(all)
                (
                    code?.let { context.getString(R.string.smartspace_boarding_pass_for, it) }
                        ?: context.getString(R.string.smartspace_boarding_pass)
                    ) to GlanceNotices.SCORE_BOARDING_PASS
            }
            GlanceNotices.PassKind.TICKET -> passName(title, body, R.string.smartspace_ticket) to GlanceNotices.SCORE_OTHER_PASS
            GlanceNotices.PassKind.PASS -> passName(title, body, R.string.smartspace_pass) to GlanceNotices.SCORE_OTHER_PASS
        }
        // The notification's own words (gate, seat, venue) go underneath, unless they only repeat the headline.
        val subtitle = listOf(title, body)
            .filter { it.isNotEmpty() && !headline.contains(it, ignoreCase = true) }
            .joinToString(" · ")
            .take(MAX_SUBTITLE)
            .ifEmpty { null }
        return passTarget(sbn.key, kind, appName, headline, subtitle, score, n.contentIntent)
    }

    /** The notification's title as the pass's name; the body's first part when there's no title; the kind only as a last resort. */
    private fun passName(title: String, body: String, kindRes: Int): String {
        val kind = context.getString(kindRes)
        val name = title.ifEmpty { body.substringBefore(" · ").substringBefore('\n') }.trim().take(MAX_LABEL)
        return name.ifEmpty { kind }
    }

    private fun logDecision(
        sbn: StatusBarNotification,
        notice: GlanceNotices.WalletNotice,
        decision: GlanceNotices.WalletDecision,
    ) {
        val line = if (decision.show) {
            "wallet: showing ${decision.kind} from ${notice.packageName} channel ${notice.channelId} category ${notice.category}"
        } else if (decision.reason.startsWith("promo")) {
            "wallet: skipped promo from ${notice.packageName} channel ${notice.channelId} (${decision.reason}, category ${notice.category})"
        } else {
            "wallet: skipped ${decision.reason} from ${notice.packageName} channel ${notice.channelId} category ${notice.category}"
        }
        if (logged.put(sbn.key, line) != line) {
            if (logged.size > MAX_LOGGED) logged.keys.firstOrNull { it != sbn.key }?.let { logged.remove(it) }
            Log.d(TAG, line)
        }
    }

    override fun sample(now: Long): List<SmartspaceTarget> = listOf(
        passTarget(
            "sample",
            GlanceNotices.PassKind.BOARDING_PASS,
            "Google Wallet",
            context.getString(R.string.smartspace_boarding_pass_for, "BA 31"),
            context.getString(R.string.smartspace_sample_boarding_details),
            GlanceNotices.SCORE_BOARDING_PASS,
            null,
        ),
    )

    private fun passTarget(
        key: String,
        kind: GlanceNotices.PassKind,
        appName: String,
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
            // The 2-row Glance: which Wallet it came from above, the pass's name, its details under it.
            bold = GlanceBold.Info(eyebrow = appName, headline = cardTitle, support = subtitle),
        )
    }

    private companion object {
        const val MAX_CARDS = 2
        const val MAX_LABEL = 30
        const val MAX_SUBTITLE = 60
        const val MAX_LOGGED = 32
        const val TAG = "FoldGlance"
    }
}
