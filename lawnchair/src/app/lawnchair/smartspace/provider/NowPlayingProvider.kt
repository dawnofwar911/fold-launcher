package app.lawnchair.smartspace.provider

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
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
import app.lawnchair.smartspace.glance.PhoneMedia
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

    /**
     * Fold: the phone's own card, and what it plays, so a house card showing the same is left out.
     * [apps] are the names the session's app goes by (the notification's app, the package's label);
     * [remote] is true when the session plays on another device (a cast from this phone).
     */
    private data class Phone(
        val target: SmartspaceTarget?,
        val title: CharSequence?,
        val artist: CharSequence?,
        val packageName: String? = null,
        val apps: List<String> = emptyList(),
        val remote: Boolean = false,
        /** Other names the session gives (album, display subtitle/description): a remote-control
         *  session for a Cast device often puts the Cast app or the device there. */
        val extras: List<String> = emptyList(),
    )

    private val phone: Flow<Phone> = callbackFlow {
        val mediaListener = MediaListener(context) {
            val tracking = it.tracking
            val info = tracking?.info
            val apps = if (tracking == null) {
                emptyList()
            } else {
                listOfNotNull(
                    runCatching { tracking.sbn?.getAppName(context)?.toString() }.getOrNull(),
                    runCatching { context.getAppName(tracking.packageName).toString() }.getOrNull(),
                ).filter { a -> a.isNotBlank() }.distinct()
            }
            trySend(
                Phone(
                    target = getSmartspaceTarget(it),
                    title = info?.title,
                    artist = info?.artist,
                    packageName = tracking?.packageName,
                    apps = apps,
                    remote = tracking?.isRemote == true,
                    extras = if (tracking == null) {
                        emptyList()
                    } else {
                        listOf(
                            MediaMetadata.METADATA_KEY_ALBUM,
                            MediaMetadata.METADATA_KEY_DISPLAY_TITLE,
                            MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
                            MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION,
                            MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                        ).mapNotNull { key -> tracking.getMetadataText(key)?.toString()?.takeIf { t -> t.isNotBlank() } }.distinct()
                    },
                ),
            )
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
        // The phone's own session and a house player showing the same playback (a cast from this
        // phone, Spotify Connect) become one card: the house card when it has Play/Pause (it says
        // which device, and its buttons work), else the phone's card with the device added. Cast
        // beats Home Assistant for the same device or track; at most three house cards in all.
        var phoneTarget = phone.target
        val houseTargets = runCatching {
            val castPlayers = cast.map { it.first }
            val haCandidates = house.filterNot { (p, _) -> GlanceCast.coveredByCast(p, castPlayers) }
            val playingCount = cast.count { it.first.playing } + haCandidates.count { it.first.playing }
            // Every house player that is the phone's playback (a cast group and its speaker can both
            // be); the first one with buttons, else the first, stands for them.
            val castMatches = if (phone.target == null) {
                emptyMap()
            } else {
                cast.mapNotNull { (p, _) ->
                    phoneMatch(phone, p.title, p.artist, p.app ?: p.statusText, p.deviceName, p.playing, playingCount)
                        ?.let { p.id to Merge(castId = p.id, device = p.deviceName, buttons = p.canPause || p.canPlay, why = it) }
                }.toMap()
            }
            val haMatches = if (phone.target == null) {
                emptyMap()
            } else {
                haCandidates.mapNotNull { (p, _) ->
                    phoneMatch(phone, p.title, p.artist, p.app, p.name, p.playing, playingCount)
                        ?.let { p.entityId to Merge(haId = p.entityId, device = p.name, buttons = p.canPause || p.canPlay, why = it) }
                }.toMap()
            }
            val all = castMatches.values + haMatches.values
            val merge = all.firstOrNull { it.buttons } ?: all.firstOrNull()
            val keepHouse = merge?.buttons == true
            logMerge(phone, merge, keepHouse)
            if (merge != null) {
                phoneTarget = if (keepHouse) null else phone.target?.let { withDevice(it, merge.device) }
            }
            val castShown = cast.filter { (p, _) -> p.id !in castMatches || (keepHouse && merge?.castId == p.id) }
            val haShown = haCandidates.filter { (p, _) -> p.entityId !in haMatches || (keepHouse && merge?.haId == p.entityId) }
            val mergedIntent = phone.target?.headerAction?.pendingIntent.takeIf { keepHouse }
            val castMakers = castShown.map { (p, art) ->
                val merged = keepHouse && merge?.castId == p.id
                val make: (Int) -> SmartspaceTarget = { i -> castTarget(p, art, i, if (merged) mergedIntent else null, merged) }
                make
            }
            val haMakers = haShown.map { (p, art) ->
                val merged = keepHouse && merge?.haId == p.entityId
                val make: (Int) -> SmartspaceTarget = { i -> houseTarget(p, art, i, if (merged) mergedIntent else null, merged) }
                make
            }
            val targets = castMakers + haMakers
            targets.take(GlanceCast.MAX_CARDS).mapIndexed { i, make -> make(i) }
        }.onFailure { Log.w(GlanceHomeAssistant.TAG, "Couldn't build house Now Playing cards", it) }
            .getOrDefault(emptyList())
        listOfNotNull(phoneTarget) + houseTargets
    }

    /** Fold: the phone's session and the house player it is (one of them by id), and why they match. */
    private data class Merge(
        val castId: String? = null,
        val haId: String? = null,
        val device: String,
        val buttons: Boolean,
        val why: String,
    )

    /**
     * Fold: why a house player is the same playback as the phone's own session, or null when it
     * isn't (someone else's cast, music on the phone itself). Asking the Assistant to play on a
     * speaker leaves a remote-control session on the phone (Google Play services' "Shared
     * controls") whose title is the Cast app ("Relaxing Sounds") and whose artist is the device
     * ("Clara's Speaker"), while the receiver has the real track, so titles alone miss it. Apart
     * from the same track, a match needs the session to be remote playback; the session's package
     * is never required to be the Cast app's.
     */
    private fun phoneMatch(
        phone: Phone,
        title: String?,
        artist: String?,
        app: String?,
        device: String,
        playing: Boolean,
        playingCount: Int,
    ): String? {
        val n = GlanceHomeAssistant::normalize
        val phoneTitle = n(phone.title)
        val phoneArtist = n(phone.artist)
        val houseApp = n(app)
        val houseDevice = n(device)
        val why = run {
            if (phoneTitle.isNotEmpty() && n(title) == phoneTitle) {
                val pa = n(artist)
                if (phoneArtist.isEmpty() || pa.isEmpty() || phoneArtist == pa || phoneArtist.contains(pa) || pa.contains(phoneArtist)) {
                    return@run "same track"
                }
            }
            if (!phone.remote) return@run null
            // Every name the session goes by: its title, artist, app labels and other metadata.
            val sessionNames = (listOfNotNull(phone.title?.toString(), phone.artist?.toString()) + phone.apps + phone.extras)
                .map { n(it) }.filter { it.isNotEmpty() }
            when {
                houseApp.isNotEmpty() && houseApp in sessionNames -> "remote session names the cast app"
                houseDevice.isNotEmpty() && sessionNames.any { it == houseDevice || it.contains(houseDevice) } ->
                    "remote session names the device"
                houseApp.isNotEmpty() && phone.packageName != null && n(phone.packageName).contains(houseApp) ->
                    "remote session of the same package"
                playing && playingCount == 1 -> "remote session, only device playing"
                else -> null
            }
        }
        logCompare(phone, title, artist, app, device, why)
        return why
    }

    // Fold: the last comparison logged per house device, so a steady state logs once.
    private val lastCompareLog = HashMap<String, String>()

    /** Fold: the fields compared, under FoldGlance, so the match rules can be tuned from debug logs. */
    private fun logCompare(phone: Phone, title: String?, artist: String?, app: String?, device: String, why: String?) {
        val line = "nowplaying: compare session[title=\"${phone.title}\" artist=\"${phone.artist}\" " +
            "pkg=${phone.packageName} apps=${phone.apps} extras=${phone.extras} remote=${phone.remote}] " +
            "house[device=\"$device\" app=\"$app\" title=\"$title\" artist=\"$artist\"] -> ${why ?: "no match"}"
        if (lastCompareLog[device] == line) return
        if (lastCompareLog.size > 16) lastCompareLog.clear()
        lastCompareLog[device] = line
        Log.d(GlanceCast.TAG, line)
    }

    /** Fold: the phone's card with the device it plays on added under the track. */
    private fun withDevice(target: SmartspaceTarget, device: String): SmartspaceTarget {
        val on = context.getString(R.string.glance_house_on_device, device)
        fun add(text: CharSequence?): CharSequence =
            if (text.isNullOrBlank() || GlanceHomeAssistant.normalize(text) == GlanceHomeAssistant.normalize(device)) {
                on
            } else {
                "$text${GlanceBold.SEPARATOR}$on"
            }
        return target.copy(
            headerAction = target.headerAction?.let { it.copy(subtitle = add(it.subtitle)) },
            bold = target.bold?.let { it.copy(support = add(it.support)) },
        )
    }

    private var lastMergeLog: String? = null

    private fun logMerge(phone: Phone, merge: Merge?, keptHouse: Boolean) {
        val line = if (merge == null) {
            null
        } else {
            "nowplaying: merged phone \"${phone.title}\" (${phone.apps.firstOrNull() ?: phone.packageName}" +
                "${if (phone.remote) ", remote" else ""}) with ${if (merge.castId != null) "cast" else "HA"} " +
                "player on ${merge.device} (${merge.why}); kept ${if (keptHouse) "house card with buttons" else "phone card + device"}"
        }
        if (line == lastMergeLog) return
        lastMergeLog = line
        if (line != null) Log.i(GlanceCast.TAG, line)
    }

    /** Fold: a Now Playing card for a Google Cast receiver: "Track", "Artist · on Kitchen Home Hub". */
    private fun castTarget(
        p: GlanceCast.Player,
        art: Icon?,
        index: Int,
        phoneIntent: PendingIntent? = null,
        merged: Boolean = false,
    ): SmartspaceTarget {
        val title = p.displayTitle.orEmpty()
        val on = context.getString(R.string.glance_house_on_device, p.deviceName)
        val second = if (p.title != null) {
            p.artist
        } else {
            // App only (Netflix on a TV): its status line when it says more than the app's name.
            p.statusText?.takeIf { GlanceHomeAssistant.normalize(it) != GlanceHomeAssistant.normalize(p.app) }
        }
        // Fold: the phone's own playback on this device puts the device first, so it isn't cut off.
        val subtitle = (if (merged) listOfNotNull(on, second) else listOfNotNull(second, on)).joinToString(GlanceBold.SEPARATOR)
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
                pendingIntent = phoneIntent,
                intent = if (phoneIntent == null) googleHomeIntent() else null,
            ),
            // The phone's own playback keeps the phone card's place.
            score = if (merged) SmartspaceScores.SCORE_MEDIA else SmartspaceScores.SCORE_MEDIA - 0.1f - index * 0.01f,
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
    private fun houseTarget(
        p: GlanceHomeAssistant.Player,
        art: Icon?,
        index: Int,
        phoneIntent: PendingIntent? = null,
        merged: Boolean = false,
    ): SmartspaceTarget {
        val title = p.displayTitle.orEmpty()
        val on = context.getString(R.string.glance_house_on_device, p.name)
        val artist = p.artist?.takeIf { p.title != null }
        val subtitle = (if (merged) listOfNotNull(on, artist) else listOfNotNull(artist, on)).joinToString(GlanceBold.SEPARATOR)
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
                pendingIntent = phoneIntent,
                intent = if (phoneIntent == null) homeAssistantIntent() else null,
            ),
            // Under the phone's own card, after the Cast cards, in the order they were picked; the
            // phone's own playback keeps the phone card's place.
            score = if (merged) SmartspaceScores.SCORE_MEDIA else SmartspaceScores.SCORE_MEDIA - 0.1f - index * 0.01f,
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
        // Fold: a tap opens the media app: the notification's intent, else the session's own
        // activity, else the app's launcher activity; only with none of those does it play/pause.
        val intent = sbn?.notification?.contentIntent ?: tracking.sessionActivity
        val launch = if (intent == null) {
            runCatching { context.packageManager.getLaunchIntentForPackage(tracking.packageName) }
                .getOrNull()?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            null
        }
        return SmartspaceTarget(
            id = "nowPlaying-${mediaInfo.hashCode()}",
            headerAction = SmartspaceAction(
                id = "nowPlayingAction-${mediaInfo.hashCode()}",
                icon = icon,
                title = title,
                subtitle = subtitle,
                pendingIntent = intent,
                intent = launch,
                onClick = if (intent == null && launch == null) Runnable { media.playPause() } else null,
            ),
            score = SmartspaceScores.SCORE_MEDIA,
            featureType = SmartspaceTarget.FeatureType.FEATURE_MEDIA,
            glanceButtons = phoneButtons(tracking), // Fold
            bold = boldInfo(title, subtitle, mediaInfo.art, sbn?.getAppName(context)), // Fold
        )
    }

    /**
     * Fold: Play/Pause (its label follows the playback state) and Next (only when the session can
     * skip), as on Enhanced Glance's media card.
     */
    private fun phoneButtons(tracking: MediaListener.MediaNotificationController): List<GlanceButton> {
        val token = runCatching { tracking.sessionToken }.getOrNull() ?: return emptyList()
        val playing = tracking.isPlayingNow
        return buildList {
            if (tracking.canPlayPause()) {
                add(
                    phoneButton(
                        if (playing) R.string.glance_house_pause else R.string.glance_house_play,
                        token,
                        if (playing) PhoneMedia.Command.PAUSE else PhoneMedia.Command.PLAY,
                    ),
                )
            }
            if (playing && tracking.canSkipNext()) {
                add(phoneButton(R.string.glance_house_next, token, PhoneMedia.Command.NEXT))
            }
        }
    }

    private fun phoneButton(labelRes: Int, token: MediaSession.Token, command: PhoneMedia.Command) = GlanceButton(
        label = context.getString(labelRes),
        url = null,
        confirm = false,
        media = PhoneMedia.Call(token, command),
    )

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
