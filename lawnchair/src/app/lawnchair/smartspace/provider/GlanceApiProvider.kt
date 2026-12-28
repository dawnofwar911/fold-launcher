package app.lawnchair.smartspace.provider

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.util.Log
import app.lawnchair.smartspace.glance.GlanceApi
import app.lawnchair.smartspace.glance.GlanceButton
import app.lawnchair.smartspace.glance.GlanceCardStore
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import com.android.launcher3.R
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/**
 * Fold Launcher: cards other apps posted through the open At a Glance API
 * (GlanceApi / docs/GLANCE_API.md). Each shows until it expires or its app removes it.
 */
class GlanceApiProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_app_cards,
        { smartspaceAppCards },
    ) {

    private val store = GlanceCardStore.get(context)
    private val icons = mutableMapOf<String, Icon>()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> = store.cards
        .flatMapLatest { cards ->
            flow {
                while (true) {
                    val now = System.currentTimeMillis()
                    val live = cards.filter { it.expiresAt == null || it.expiresAt > now }
                    if (live.size != cards.size) store.pruneExpired(now)
                    emit(live.map { toTarget(it) })
                    val next = live.mapNotNull { it.expiresAt }.minOrNull() ?: return@flow
                    delay(next - now + 50)
                }
            }
        }
        .distinctUntilChanged()

    private fun toTarget(card: GlanceApi.Card): SmartspaceTarget = SmartspaceTarget(
        id = "appCard-${card.id}",
        headerAction = SmartspaceAction(
            id = "appCardAction-${card.id}-${card.postedAt}",
            icon = iconFor(card.icon),
            title = card.title,
            subtitle = card.subtitle,
            intent = card.tapUri?.let { tapIntent(it) },
        ),
        score = card.score,
        featureType = SmartspaceTarget.FeatureType.FEATURE_REMINDER,
        glanceButtons = card.buttons,
    )

    override fun sample(now: Long): List<SmartspaceTarget> = listOf(
        toTarget(
            GlanceApi.Card(
                id = "sample",
                title = context.getString(R.string.smartspace_sample_app_card),
                subtitle = context.getString(R.string.smartspace_sample_app_card_subtitle),
                icon = "home",
                score = GlanceApi.SCORE_NORMAL,
                expiresAt = null,
                tapUri = null,
                postedAt = now,
            ),
        ),
        // A card with a button, as Home Assistant would post one.
        toTarget(
            GlanceApi.Card(
                id = "sample-button",
                title = context.getString(R.string.glance_button_sample_title),
                subtitle = context.getString(R.string.smartspace_sample_app_card_subtitle),
                icon = "home",
                score = GlanceApi.SCORE_NORMAL,
                expiresAt = null,
                tapUri = null,
                postedAt = now,
                buttons = listOf(
                    GlanceButton(
                        label = context.getString(R.string.glance_button_sample_label),
                        url = null,
                        confirm = true,
                    ),
                ),
            ),
        ),
    )

    /**
     * Only plain VIEW links (https:, geo:, homeassistant:, …) open from a posted card, and never
     * one of the launcher's own screens: the launcher must not become a way for another app to
     * start activities it couldn't start itself.
     */
    private fun tapIntent(uri: String): Intent? {
        val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        if (scheme in BLOCKED_SCHEMES) {
            Log.d(GlanceApi.TAG, "Ignoring tap_uri with scheme $scheme")
            return null
        }
        val intent = Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val target = runCatching { context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName }.getOrNull()
        if (target == context.packageName) return null
        return intent
    }

    private fun iconFor(name: String?): Icon = icons.getOrPut(name ?: "") {
        val res = when (name) {
            "event" -> R.drawable.ic_smartspace_event
            "timer" -> R.drawable.ic_smartspace_timer
            "flight" -> R.drawable.ic_smartspace_flight
            "parcel" -> R.drawable.ic_smartspace_parcel
            "alarm" -> R.drawable.ic_smartspace_alarm
            "headphones" -> R.drawable.ic_smartspace_headphones
            "ticket" -> R.drawable.ic_smartspace_pass
            "home" -> R.drawable.ic_smartspace_home
            "bell" -> R.drawable.ic_smartspace_bell
            else -> R.drawable.ic_smartspace_info
        }
        Icon.createWithResource(context, res)
    }

    private companion object {
        val BLOCKED_SCHEMES = setOf("intent", "android-app", "content", "file", "javascript", "data")
    }
}
