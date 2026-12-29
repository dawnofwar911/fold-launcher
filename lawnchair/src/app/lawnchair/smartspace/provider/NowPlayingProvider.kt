package app.lawnchair.smartspace.provider

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.util.Log
import app.lawnchair.BlankActivity
import app.lawnchair.getAppName
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceButton
import app.lawnchair.smartspace.glance.GlanceCast
import app.lawnchair.smartspace.glance.GlanceHomeAssistant
import app.lawnchair.smartspace.glance.GlanceImages
import app.lawnchair.smartspace.glance.HomeAssistantCredentials
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceScores
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.components.isNotificationServiceEnabled
import app.lawnchair.ui.preferences.components.notificationDotsEnabled
import app.lawnchair.ui.preferences.navigation.General
import com.android.launcher3.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart

class NowPlayingProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_now_playing,
        { smartspaceNowPlaying },
    ) {

    private val defaultIcon = Icon.createWithResource(context, R.drawable.ic_music_note)

    /** Fold: the phone's own card, and what it plays, so a house card showing the same is left out. */
    private data class Phone(val target: SmartspaceTarget?, val title: CharSequence?, val artist: CharSequence?)

    private val phone: Flow<Phone> = callbackFlow {
        val mediaListener = MediaListener(context) {
            val info = it.tracking?.info
            trySend(Phone(getSmartspaceTarget(it), info?.title, info?.artist))
        }
        mediaListener.onResume()
        awaitClose { mediaListener.onPause() }
    }

    private val houseCredentials = HomeAssistantCredentials.get(context)

    /** Fold: other devices at home playing, from Home Assistant, with their artwork once loaded. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val house: Flow<List<Pair<GlanceHomeAssistant.Player, Icon?>>> =
        GlanceHomeAssistant.players(context)
            .distinctUntilChanged()
            .flatMapLatest { players ->
                flow {
                    val config = houseCredentials.config.value
                    emit(players.map { it to GlanceHomeAssistant.cachedArt(config, it.picture) })
                    if (players.any { it.picture != null && GlanceHomeAssistant.cachedArt(config, it.picture) == null }) {
                        emit(players.map { it to GlanceHomeAssistant.art(config, it.picture) })
                    }
                }
            }
            .catch {
                if (it is CancellationException) throw it
                Log.w(GlanceHomeAssistant.TAG, "House Now Playing cards failed", it)
                emit(emptyList())
            }

    /** Fold: Google Cast receivers on the Wi-Fi playing, with their artwork once loaded. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val cast: Flow<List<Pair<GlanceCast.Player, Icon?>>> =
        GlanceCast.players(context)
            .distinctUntilChanged()
            .flatMapLatest { players ->
                flow {
                    emit(players.map { it to GlanceImages.cached(it.imageUrl) })
                    if (players.any { it.imageUrl != null && GlanceImages.cached(it.imageUrl) == null }) {
                        emit(players.map { it to GlanceImages.load(context, it.imageUrl) })
                    }
                }
            }
            .catch {
                if (it is CancellationException) throw it
                Log.w(GlanceCast.TAG, "Cast Now Playing cards failed", it)
                emit(emptyList())
            }

    override val internalTargets = combine(
        phone.onStart { emit(Phone(null, null, null)) },
        cast.onStart { emit(emptyList()) },
        house.onStart { emit(emptyList()) },
    ) { phone, cast, house ->
        // The phone's own session comes first; a house player showing the same track (Spotify
        // Connect, a cast from this phone) isn't shown twice. Cast beats Home Assistant for the same
        // device or track; at most three house cards in all.
        val houseTargets = runCatching {
            val castShown = cast.filterNot { (p, _) -> GlanceCast.sameAsPhone(p, phone.title, phone.artist) }
            val castPlayers = cast.map { it.first }
            val haShown = house
                .filterNot { (p, _) -> GlanceHomeAssistant.sameAsPhone(p, phone.title, phone.artist) }
                .filterNot { (p, _) -> GlanceCast.coveredByCast(p, castPlayers) }
            val targets = castShown.map { (p, art) -> { i: Int -> castTarget(p, art, i) } } +
                haShown.map { (p, art) -> { i: Int -> houseTarget(p, art, i) } }
            targets.take(GlanceCast.MAX_CARDS).mapIndexed { i, make -> make(i) }
        }.onFailure { Log.w(GlanceHomeAssistant.TAG, "Couldn't build house Now Playing cards", it) }
            .getOrDefault(emptyList())
        listOfNotNull(phone.target) + houseTargets
    }

    /** Fold: a Now Playing card for a Google Cast receiver: "Track", "Artist · on Kitchen Home Hub". */
    private fun castTarget(p: GlanceCast.Player, art: Icon?, index: Int): SmartspaceTarget {
        val title = p.displayTitle.orEmpty()
        val on = context.getString(R.string.glance_house_on_device, p.deviceName)
        val second = if (p.title != null) {
            p.artist
        } else {
            // App only (Netflix on a TV): its status line when it says more than the app's name.
            p.statusText?.takeIf { GlanceHomeAssistant.normalize(it) != GlanceHomeAssistant.normalize(p.app) }
        }
        val subtitle = listOfNotNull(second, on).joinToString(GlanceBold.SEPARATOR)
        val app = p.app?.takeIf { p.title != null && it != second }
        val label = context.getString(R.string.glance_bold_now_playing)
        val buttons = buildList {
            when {
                p.playing && p.canPause -> add(castButton(R.string.glance_house_pause, p, GlanceCast.Command.PAUSE))
                p.paused && p.canPlay -> add(castButton(R.string.glance_house_play, p, GlanceCast.Command.PLAY))
            }
            if (p.canNext && p.playing) add(castButton(R.string.glance_house_next, p, GlanceCast.Command.NEXT))
        }
        return SmartspaceTarget(
            id = "houseNowPlaying-${p.id}",
            headerAction = SmartspaceAction(
                id = "houseNowPlayingAction-${p.id}",
                icon = defaultIcon,
                title = title,
                subtitle = subtitle,
                intent = googleHomeIntent(),
            ),
            score = SmartspaceScores.SCORE_MEDIA - 0.1f - index * 0.01f,
            featureType = SmartspaceTarget.FeatureType.FEATURE_MEDIA,
            glanceButtons = buttons,
            bold = GlanceBold.Info(
                eyebrow = app?.let { "$label${GlanceBold.SEPARATOR}$it" } ?: label,
                headline = title,
                support = subtitle,
                visuals = listOf(art ?: defaultIcon),
                visualStyle = if (art != null) GlanceBold.VisualStyle.ROUNDED else GlanceBold.VisualStyle.TONAL,
            ),
        )
    }

    private fun castButton(labelRes: Int, p: GlanceCast.Player, command: GlanceCast.Command) = GlanceButton(
        label = context.getString(labelRes),
        url = null,
        confirm = false,
        cast = GlanceCast.Call(p.id, command),
    )

    /** The Google Home app, if installed. */
    private fun googleHomeIntent(): Intent? = runCatching {
        context.packageManager.getLaunchIntentForPackage(GOOGLE_HOME_PACKAGE)
    }.getOrNull()?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Fold: a Now Playing card for a Home Assistant media player: "Track", "Artist · on Living Room TV". */
    private fun houseTarget(p: GlanceHomeAssistant.Player, art: Icon?, index: Int): SmartspaceTarget {
        val title = p.displayTitle.orEmpty()
        val on = context.getString(R.string.glance_house_on_device, p.name)
        val artist = p.artist?.takeIf { p.title != null }
        val subtitle = listOfNotNull(artist, on).joinToString(GlanceBold.SEPARATOR)
        val app = p.app?.takeIf { p.title != null && it != artist }
        val label = context.getString(R.string.glance_bold_now_playing)
        val buttons = buildList {
            when {
                p.playing && p.canPause -> add(houseButton(R.string.glance_house_pause, p, "media_play_pause"))
                p.paused && p.canPlay -> add(houseButton(R.string.glance_house_play, p, "media_play_pause"))
            }
            if (p.canNext && p.playing) add(houseButton(R.string.glance_house_next, p, "media_next_track"))
        }
        return SmartspaceTarget(
            id = "houseNowPlaying-${p.entityId}",
            headerAction = SmartspaceAction(
                id = "houseNowPlayingAction-${p.entityId}",
                icon = defaultIcon,
                title = title,
                subtitle = subtitle,
                intent = homeAssistantIntent(),
            ),
            // Under the phone's own card, after the Cast cards, in the order they were picked.
            score = SmartspaceScores.SCORE_MEDIA - 0.1f - index * 0.01f,
            featureType = SmartspaceTarget.FeatureType.FEATURE_MEDIA,
            glanceButtons = buttons,
            bold = GlanceBold.Info(
                eyebrow = app?.let { "$label${GlanceBold.SEPARATOR}$it" } ?: label,
                headline = title,
                support = subtitle,
                visuals = listOf(art ?: defaultIcon),
                visualStyle = if (art != null) GlanceBold.VisualStyle.ROUNDED else GlanceBold.VisualStyle.TONAL,
            ),
        )
    }

    private fun houseButton(labelRes: Int, p: GlanceHomeAssistant.Player, service: String) = GlanceButton(
        label = context.getString(labelRes),
        url = null,
        confirm = false,
        homeAssistant = GlanceHomeAssistant.Call(p.entityId, service),
    )

    /** The Home Assistant app if it's installed, else Home Assistant in the browser. */
    private fun homeAssistantIntent(): Intent? = runCatching {
        context.packageManager.getLaunchIntentForPackage(GlanceHomeAssistant.HA_APP_PACKAGE)
            ?: houseCredentials.config.value?.baseUrl?.takeIf { it.isNotEmpty() }?.let { Intent(Intent.ACTION_VIEW, Uri.parse(it)) }
    }.getOrNull()?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun getSmartspaceTarget(media: MediaListener): SmartspaceTarget? {
        val tracking = media.tracking ?: return null
        val title = tracking.info.title ?: return null

        val sbn = tracking.sbn
        val icon = sbn.notification.smallIcon ?: defaultIcon

        val mediaInfo = tracking.info
        val subtitle = mediaInfo.artist?.takeIf { it.isNotEmpty() }
            ?: sbn?.getAppName(context)
            ?: context.getAppName(tracking.packageName)
        val intent = sbn?.notification?.contentIntent
        return SmartspaceTarget(
            id = "nowPlaying-${mediaInfo.hashCode()}",
            headerAction = SmartspaceAction(
                id = "nowPlayingAction-${mediaInfo.hashCode()}",
                icon = icon,
                title = title,
                subtitle = subtitle,
                pendingIntent = intent,
                onClick = if (intent == null) Runnable { media.toggle(true) } else null,
            ),
            score = SmartspaceScores.SCORE_MEDIA,
            featureType = SmartspaceTarget.FeatureType.FEATURE_MEDIA,
            bold = boldInfo(title, subtitle, mediaInfo.art, sbn?.getAppName(context)), // Fold
        )
    }

    // Fold: one Icon per album art bitmap, so a rebuilt card doesn't reload the same art
    private var artBitmap: Bitmap? = null
    private var artIcon: Icon? = null

    /**
     * Fold: the 2-row Glance: "Now playing" (and the app) above, the track as the headline, the
     * artist under it, and the album art at the end (the music note on a tonal circle without art).
     */
    private fun boldInfo(title: CharSequence, artist: CharSequence?, art: Bitmap?, app: CharSequence?): GlanceBold.Info {
        val visual = art?.let {
            if (it !== artBitmap) {
                artBitmap = it
                artIcon = Icon.createWithBitmap(it)
            }
            artIcon
        }
        val label = context.getString(R.string.glance_bold_now_playing)
        return GlanceBold.Info(
            eyebrow = app?.takeIf { it.isNotBlank() && it != artist }?.let { "$label${GlanceBold.SEPARATOR}$it" } ?: label,
            headline = title,
            support = artist,
            visuals = listOf(visual ?: defaultIcon),
            visualStyle = if (visual != null) GlanceBold.VisualStyle.ROUNDED else GlanceBold.VisualStyle.TONAL,
        )
    }

    /** Fold: a track for the preview, so the 2-row Glance's media layout can be seen. */
    override fun sample(now: Long): List<SmartspaceTarget> {
        val title = context.getString(R.string.glance_bold_sample_track)
        val artist = context.getString(R.string.glance_bold_sample_artist)
        return listOf(
            SmartspaceTarget(
                id = "nowPlaying-sample",
                headerAction = SmartspaceAction(
                    id = "nowPlayingAction-sample",
                    icon = defaultIcon,
                    title = title,
                    subtitle = artist,
                ),
                score = SmartspaceScores.SCORE_MEDIA,
                featureType = SmartspaceTarget.FeatureType.FEATURE_MEDIA,
                bold = GlanceBold.Info(
                    eyebrow = context.getString(R.string.glance_bold_now_playing),
                    headline = title,
                    support = artist,
                    visuals = listOf(defaultIcon),
                    visualStyle = GlanceBold.VisualStyle.TONAL,
                ),
            ),
        )
    }

    override suspend fun requiresSetup(): Boolean = isNotificationServiceEnabled(context = context).not() ||
        notificationDotsEnabled(context = context).first().not()

    override suspend fun startSetup(activity: Activity) {
        val intent = PreferenceActivity.createIntent(activity, General)
        val message = activity.getString(
            R.string.event_provider_missing_notification_dots,
            activity.getString(providerName),
        )
        BlankActivity.startBlankActivityDialog(
            activity,
            intent,
            activity.getString(R.string.title_missing_notification_access),
            message,
            context.getString(R.string.title_change_settings),
        )
    }
}

/** Fold: the Google Home app, opened from a Cast Now Playing card. */
private const val GOOGLE_HOME_PACKAGE = "com.google.android.apps.chromecast.app"
