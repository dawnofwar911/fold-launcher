package app.lawnchair.smartspace.glance

import android.content.Context
import android.net.Uri
import android.os.Bundle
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
import org.json.JSONArray
import org.json.JSONObject

/**
 * Origami: a small button on a posted At a Glance card (action1_* / action2_* extras, see
 * docs/GLANCE_API.md). Pressing it POSTs to [url] in the background; no browser opens.
 *
 * [url] is null for an inert button, as in Preview cards: it draws but does nothing.
 * [homeAssistant] is set instead of [url] on the house Now Playing cards: a media_player service
 * call to the user's own Home Assistant (see [GlanceHomeAssistant]).
 */
data class GlanceButton(
    val label: String,
    val url: String?,
    val confirm: Boolean,
    val homeAssistant: GlanceHomeAssistant.Call? = null,
    /** Set instead of [url] on a house Now Playing card from a Google Cast receiver ([GlanceCast]). */
    val cast: GlanceCast.Call? = null,
    /**
     * Origami: a button on an Enhanced Glance app card (launcher API v1 final): its stable id
     * ("button.action1", "button.cast.pause", …) and the app's card id. Pressing it asks the app to
     * press it (performAction) instead of POSTing [url] here.
     */
    val appButton: AppButton? = null,
    /** Fold: set instead of [url] on the phone's own Now Playing card (Play/Pause, Next). */
    val media: PhoneMedia.Call? = null,
) {
    /** Origami: where an Enhanced Glance app button is routed: performAction(targetId, id). */
    data class AppButton(val targetId: String, val id: String)
}

object GlanceButtons {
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

    /** Reads action1_* and action2_* from a GLANCE_POST broadcast. Bad buttons are dropped, logged. */
    fun from(extras: Bundle): List<GlanceButton> = (1..MAX_BUTTONS).mapNotNull { n ->
        val label = extras.text("action${n}_label")?.take(MAX_LABEL)
        val rawUrl = extras.text("action${n}_url")
        when {
            label.isNullOrBlank() && rawUrl.isNullOrBlank() -> null
            label.isNullOrBlank() -> {
                Log.d(GlanceApi.TAG, "Ignoring action$n: no label")
                null
            }
            rawUrl.isNullOrBlank() || !isHttps(rawUrl) || rawUrl.length > MAX_URL -> {
                Log.w(GlanceApi.TAG, "Ignoring action$n: the url must be https")
                null
            }
            else -> GlanceButton(label = label, url = rawUrl, confirm = extras.flag("action${n}_confirm"))
        }
    }

    fun isHttps(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        return uri.scheme?.lowercase(Locale.ROOT) == "https" && !uri.host.isNullOrBlank()
    }

    fun toJson(buttons: List<GlanceButton>): JSONArray = JSONArray().also { array ->
        buttons.forEach { b ->
            array.put(JSONObject().put("label", b.label).putOpt("url", b.url).put("confirm", b.confirm))
        }
    }

    fun fromJson(array: JSONArray?): List<GlanceButton> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val label = o.optString("label").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url = o.optString("url").takeIf { o.has("url") && isHttps(it) } ?: return@mapNotNull null
            GlanceButton(label = label, url = url, confirm = o.optBoolean("confirm", false))
        }.take(MAX_BUTTONS)
    }

    /** A tap on a button: confirm first if it asks to, then send. Must run on the main thread. */
    fun press(context: Context, button: GlanceButton) {
        button.media?.let { call ->
            PhoneMedia.press(context, call)
            return
        }
        button.cast?.let { call ->
            runCatching { GlanceCast.press(context, call) }
                .onFailure { Log.w(GlanceCast.TAG, "Cast button failed", it) }
            return
        }
        button.appButton?.let { app ->
            pressAppButton(context, button, app)
            return
        }
        button.homeAssistant?.let { call ->
            runCatching { GlanceHomeAssistant.press(context, call) }
                .onFailure { Log.w(GlanceHomeAssistant.TAG, "Home Assistant button failed", it) }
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
            Log.w(GlanceApi.TAG, "Couldn't show the confirm dialog", it)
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
            client.pressButton(app.targetId, app.id)
            return
        }
        runCatching {
            MaterialAlertDialogBuilder(themed(context))
                .setTitle(context.getString(R.string.glance_button_confirm_title, button.label))
                .setPositiveButton(button.label) { _, _ -> client.pressButton(app.targetId, app.id) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }.onFailure {
            // Never press without the confirmation the sender asked for.
            Log.w(GlanceApi.TAG, "Couldn't show the confirm dialog", it)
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
            if (code !in 200..299) Log.w(GlanceApi.TAG, "Button POST answered $code")
            code in 200..299
        } finally {
            connection.disconnect()
        }
    }.getOrElse {
        Log.w(GlanceApi.TAG, "Button POST failed", it)
        false
    }

    private fun isHomeAssistant(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        return host.endsWith("nabu.casa") || uri.path.orEmpty().startsWith("/api/webhook/")
    }

    @Suppress("DEPRECATION")
    private fun Bundle.text(key: String): String? = get(key)?.toString()?.trim()

    @Suppress("DEPRECATION")
    private fun Bundle.flag(key: String): Boolean = when (val v = get(key)) {
        is Boolean -> v
        is Number -> v.toInt() != 0
        is String -> v.trim().lowercase(Locale.ROOT) in setOf("true", "1", "yes", "on")
        else -> false
    }
}
