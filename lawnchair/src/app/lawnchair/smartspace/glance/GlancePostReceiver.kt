package app.lawnchair.smartspace.glance

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.security.MessageDigest

/**
 * Fold Launcher: takes GLANCE_POST / GLANCE_REMOVE broadcasts from apps holding the launcher's
 * POST_GLANCE permission. The manifest makes the system enforce the permission, so anything
 * that arrives here is allowed.
 */
open class GlancePostReceiver : BroadcastReceiver() {

    /** Whether this broadcast may change the cards. */
    protected open fun isAllowed(context: Context, intent: Intent): Boolean = true

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != GlanceApi.ACTION_POST && action != GlanceApi.ACTION_REMOVE) return
        if (!isAllowed(context, intent)) return
        val store = GlanceCardStore.get(context)
        when (action) {
            GlanceApi.ACTION_POST -> GlanceApi.cardFrom(intent.extras, System.currentTimeMillis())?.let { store.post(it) }
            GlanceApi.ACTION_REMOVE -> intent.getStringExtra(GlanceApi.EXTRA_ID)?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { store.remove(it) }
        }
    }
}

/**
 * Fold Launcher: the open door, for apps that can't hold another app's permission (Tasker,
 * Home Assistant). Off unless the user turns on "Allow apps to post to At a Glance"; then a
 * broadcast must carry the user's key, or on Android 14+ come from a trusted app that shared
 * its identity with BroadcastOptions.setShareIdentityEnabled(true).
 */
class GlanceOpenPostReceiver : GlancePostReceiver() {

    override fun isAllowed(context: Context, intent: Intent): Boolean {
        val store = GlanceCardStore.get(context)
        if (!store.allowOpen.value) {
            Log.d(GlanceApi.TAG, "Ignored a broadcast: \"Allow apps to post\" is off")
            return false
        }
        val key = intent.getStringExtra(GlanceApi.EXTRA_KEY)?.trim()
        if (key != null && sameKey(key, store.key.value)) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val sender = sentFromPackage
            if (sender != null && sender in store.trustedSet()) return true
        }
        Log.d(GlanceApi.TAG, "Ignored a broadcast without the right key")
        return false
    }

    private fun sameKey(a: String, b: String) =
        MessageDigest.isEqual(a.lowercase().toByteArray(), b.lowercase().toByteArray())
}
