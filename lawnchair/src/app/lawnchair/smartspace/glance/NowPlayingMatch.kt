package app.lawnchair.smartspace.glance

import java.util.Locale

/**
 * Origami: the Now Playing one-card rule (NowPlayingProvider.phoneMatch): whether a house player
 * (Cast or Home Assistant) is the same playback as the phone's own media session.
 *
 * Pure logic (no Android types) so it can be unit tested against the shared golden fixtures in
 * fold/parity/fixtures (docs/PARITY.md). Same code as Enhanced Glance's NowPlayingMatch; keep the
 * two in step until both use origami-core.
 */
object NowPlayingMatch {

    /** What the phone's own media session says about itself. */
    data class Session(
        val title: CharSequence?,
        val artist: CharSequence?,
        val packageName: String? = null,
        /** The app's labels (notification and package). */
        val apps: List<String> = emptyList(),
        /** Remote playback (a remote-control session for a Cast device). */
        val remote: Boolean = false,
        /** Other names the session gives (album, display subtitle/description, album artist). */
        val extras: List<String> = emptyList(),
    )

    /** Lowercase letters and digits only: "Clara's Speaker" and "claras speaker" compare equal. */
    fun normalize(text: CharSequence?): String =
        text?.toString()?.lowercase(Locale.ROOT)?.filter { it.isLetterOrDigit() }.orEmpty()

    /** Same title, and artists that agree (or one is missing, or one contains the other). */
    fun sameTrack(phoneTitle: CharSequence?, phoneArtist: CharSequence?, title: CharSequence?, artist: CharSequence?): Boolean {
        val t = normalize(phoneTitle)
        if (t.isEmpty() || normalize(title) != t) return false
        val a = normalize(phoneArtist)
        val pa = normalize(artist)
        return a.isEmpty() || pa.isEmpty() || a == pa || a.contains(pa) || pa.contains(a)
    }

    /**
     * Why a house player is the same playback as the phone's own session, or null when it isn't
     * (someone else's cast, music on the phone itself). Asking the Assistant to play on a speaker
     * leaves a remote-control session on the phone (Google Play services' "Shared controls") whose
     * title is the Cast app ("Relaxing Sounds") and whose artist is the device ("Clara's Speaker"),
     * while the receiver has the real track, so titles alone miss it. Apart from the same track, a
     * match needs the session to be remote playback; the session's package is never required to
     * be the Cast app's.
     */
    fun why(
        phone: Session,
        title: String?,
        artist: String?,
        app: String?,
        device: String,
        playing: Boolean,
        playingCount: Int,
    ): String? {
        val houseApp = normalize(app)
        val houseDevice = normalize(device)
        if (sameTrack(phone.title, phone.artist, title, artist)) return "same track"
        if (!phone.remote) return null
        // Every name the session goes by: its title, artist, app labels and other metadata.
        val sessionNames = (listOfNotNull(phone.title?.toString(), phone.artist?.toString()) + phone.apps + phone.extras)
            .map { normalize(it) }.filter { it.isNotEmpty() }
        return when {
            houseApp.isNotEmpty() && houseApp in sessionNames -> "remote session names the cast app"
            houseDevice.isNotEmpty() && sessionNames.any { it == houseDevice || it.contains(houseDevice) } ->
                "remote session names the device"
            houseApp.isNotEmpty() && phone.packageName != null && normalize(phone.packageName).contains(houseApp) ->
                "remote session of the same package"
            playing && playingCount == 1 -> "remote session, only device playing"
            else -> null
        }
    }
}
