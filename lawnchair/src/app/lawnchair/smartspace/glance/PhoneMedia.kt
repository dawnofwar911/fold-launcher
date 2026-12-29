package app.lawnchair.smartspace.glance

import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.util.Log

/**
 * Fold: the Play/Pause and Next buttons on the phone's own Now Playing card. They act on the
 * media session through its transport controls, the way Enhanced Glance's media card does.
 */
object PhoneMedia {
    enum class Command { PLAY, PAUSE, NEXT }

    /** One button: the session it acts on and what it does. */
    data class Call(val token: MediaSession.Token, val command: Command)

    fun press(context: Context, call: Call) {
        runCatching {
            val controls = MediaController(context, call.token).transportControls
            when (call.command) {
                Command.PLAY -> controls.play()
                Command.PAUSE -> controls.pause()
                Command.NEXT -> controls.skipToNext()
            }
            Log.d(GlanceCast.TAG, "nowplaying: phone ${call.command.name.lowercase()}")
        }.onFailure { Log.w(GlanceCast.TAG, "nowplaying: phone ${call.command} failed", it) }
    }
}
