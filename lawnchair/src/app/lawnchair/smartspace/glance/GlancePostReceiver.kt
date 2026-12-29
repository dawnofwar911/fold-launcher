package app.lawnchair.smartspace.glance

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import app.lawnchair.util.EnhancedAppIdentity
import app.lawnchair.util.EnhancedAppPins
import java.security.MessageDigest

/**
 * Origami: GLANCE_POST / GLANCE_REMOVE broadcasts sent to Origami (docs/GLANCE_API.md), from apps
 * holding the launcher's POST_GLANCE permission (the manifest makes the system enforce it).
 *
 * Origami no longer draws posted cards itself: Enhanced Glance is the only extended Glance. So an
 * allowed broadcast is forwarded unchanged to Enhanced Glance (same action, same extras), with
 * Origami's key, which Enhanced Glance accepts as the launcher's host key (handed over by
 * EnhancedGlanceAppClient while "Allow apps to post" is on). Automations that target Origami's
 * package (`am broadcast -p dev.dawnofwar911.foldlauncher …`, Home Assistant's
 * intent_package_name) keep working. Nothing is forwarded to an Enhanced Glance that isn't
 * installed or isn't signed by a pinned key, since the broadcast carries the user's key.
 */
open class GlancePostReceiver : BroadcastReceiver() {

    /** Whether this broadcast may change the cards. */
    protected open fun isAllowed(context: Context, intent: Intent): Boolean = true

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != GlanceApi.ACTION_POST && action != GlanceApi.ACTION_REMOVE) return
        if (!isAllowed(context, intent)) return
        runCatching { forward(context, intent, action) }
            .onFailure { Log.w(GlanceApi.TAG, "Couldn't forward $action to Enhanced Glance", it) }
    }

    private fun forward(context: Context, intent: Intent, action: String) {
        val target = EnhancedAppPins.ENHANCED_GLANCE_PACKAGE
        val installed = runCatching { context.packageManager.getPackageInfo(target, 0) }.isSuccess
        if (!installed) {
            Log.i(GlanceApi.TAG, "Dropped $action: Enhanced Glance isn't installed (Origami no longer shows posted cards itself)")
            return
        }
        if (!EnhancedAppIdentity.isTrusted(context, target, EnhancedAppPins.ENHANCED_GLANCE, GlanceApi.TAG)) {
            Log.w(GlanceApi.TAG, "Dropped $action: $target isn't signed by a pinned key")
            return
        }
        val store = GlanceCardStore.get(context)
        val forwarded = Intent(action).setPackage(target)
        intent.extras?.let { forwarded.putExtras(it) }
        // Enhanced Glance checks the key; Origami's own key is its host key there.
        forwarded.putExtra(GlanceApi.EXTRA_KEY, store.key.value.trim())
        if (!store.allowOpen.value) {
            Log.i(GlanceApi.TAG, "Forwarding $action, but \"Allow apps to post\" is off, so Enhanced Glance doesn't hold Origami's key")
        }
        context.sendBroadcast(forwarded)
        Log.d(GlanceApi.TAG, "Forwarded $action to Enhanced Glance")
    }
}

/** Origami: the open receiver (Tasker, Home Assistant): the user's key, or a trusted sender. */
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
