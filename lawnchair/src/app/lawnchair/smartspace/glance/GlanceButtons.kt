package app.lawnchair.smartspace.glance

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.ContextThemeWrapper
import android.widget.Toast
import app.lawnchair.smartspace.glance.app.EnhancedGlanceAppClient
import com.android.launcher3.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Origami: a small button on an At a Glance card. An Enhanced Glance app button is pressed through
 * the app ([appButton]); otherwise pressing it POSTs to [url] in the background; no browser opens.
 *
 * [url] is null for an inert button, as in Preview cards: it draws but does nothing.
 */
data class GlanceButton(
    val label: String,
    val url: String?,
    val confirm: Boolean,
    /**
     * Origami: a button on an Enhanced Glance app card (launcher API v1 final): its stable id
     * ("button.action1", "button.cast.pause", …) and the app's card id. Pressing it asks the app to
     * press it (performAction) instead of POSTing [url] here.
     */
    val appButton: AppButton? = null,
    /**
     * Origami: the one button to press (Enhanced Glance's `primary`, a ringing phone timer's Stop),
     * drawn as a filled accent pill. Absent = false.
     */
    val primary: Boolean = false,
    /**
     * Origami: what a phone timer button does (Enhanced Glance's `role`, [GlanceButtonRoles]):
     * its small icon and accessibility text. [GlanceButtonRoles.OTHER] for every other button.
     */
    val role: String = GlanceButtonRoles.OTHER,
) {
    /** Origami: where an Enhanced Glance app button is routed: performAction(targetId, id). */
    data class AppButton(val targetId: String, val id: String)
}

object GlanceButtons {
    private const val TAG = "GlanceButtons"
    const val MAX_BUTTONS = 2
    const val MAX_LABEL = 20
    const val MAX_URL = 2048

    private const val TIMEOUT_MS = 10_000
    private const val DEBOUNCE_MS = 1_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Urls with a request in flight, and when each button was last pressed, for debouncing. */
    private val inFlight = mutableSetOf<String>()
    private var lastPressKey: String? = null
    private var lastPressAt = 0L

    /** A tap on a button: confirm first if it asks to, then send. Must run on the main thread. */
    fun press(context: Context, button: GlanceButton) {
        button.appButton?.let { app ->
            pressAppButton(context, button, app)
            return
        }
        val url = button.url ?: return
        val now = SystemClock.elapsedRealtime()
        val key = "${button.label}\u0000$url"
        if (key == lastPressKey && now - lastPressAt < DEBOUNCE_MS) return
        lastPressKey = key
        lastPressAt = now
        if (url in inFlight) return

        if (!button.confirm) {
            send(context, url)
            return
        }
        runCatching {
            MaterialAlertDialogBuilder(themed(context))
                .setTitle(context.getString(R.string.glance_button_confirm_title, button.label))
                .setPositiveButton(button.label) { _, _ -> send(context, url) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }.onFailure {
            // Never send without the confirmation the sender asked for.
            Log.w(TAG, "Couldn't show the confirm dialog", it)
        }
    }

    /**
     * Origami: an Enhanced Glance app button. The app presses it and reports the result itself, so
     * nothing is POSTed here. A confirm button shows Origami's own "<label>?" dialog first, and the
     * app is only asked after the user confirms (performAction presses without asking).
     */
    private fun pressAppButton(context: Context, button: GlanceButton, app: GlanceButton.AppButton) {
        val now = SystemClock.elapsedRealtime()
        val key = "app\u0000${app.targetId}\u0000${app.id}"
        if (key == lastPressKey && now - lastPressAt < DEBOUNCE_MS) return
        lastPressKey = key
        lastPressAt = now
        val client = EnhancedGlanceAppClient.get(context)
        if (!button.confirm) {
            client.pressButton(app.targetId, app.id, button.role)
            return
        }
        runCatching {
            MaterialAlertDialogBuilder(themed(context))
                .setTitle(context.getString(R.string.glance_button_confirm_title, button.label))
                .setPositiveButton(button.label) { _, _ -> client.pressButton(app.targetId, app.id, button.role) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }.onFailure {
            // Never press without the confirmation the sender asked for.
            Log.w(TAG, "Couldn't show the confirm dialog", it)
        }
    }

    private fun themed(context: Context): Context =
        ContextThemeWrapper(context, com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight)

    private fun send(context: Context, url: String) {
        if (!inFlight.add(url)) return
        val app = context.applicationContext
        scope.launch {
            val result = withContext(Dispatchers.IO) { post(url) }
            inFlight.remove(url)
            val message = when {
                result -> R.string.glance_button_done
                isHomeAssistant(url) -> R.string.glance_button_failed_home_assistant
                else -> R.string.glance_button_failed
            }
            Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
        }
    }

    /** True on a 2xx answer. */
    private fun post(url: String): Boolean = runCatching {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            val body = "{}".toByteArray()
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            if (code !in 200..299) Log.w(TAG, "Button POST answered $code")
            code in 200..299
        } finally {
            connection.disconnect()
        }
    }.getOrElse {
        Log.w(TAG, "Button POST failed", it)
        false
    }

    private fun isHomeAssistant(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        return host.endsWith("nabu.casa") || uri.path.orEmpty().startsWith("/api/webhook/")
    }
}
