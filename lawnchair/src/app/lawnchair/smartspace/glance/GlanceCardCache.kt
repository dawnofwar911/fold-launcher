package app.lawnchair.smartspace.glance

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.util.Base64
import android.util.Log
import androidx.annotation.WorkerThread
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.smartspace.model.SmartspaceTarget.FeatureType
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: the last At a Glance cards, kept in a small JSON file in app storage so a cold
 * start (switching from another launcher, or the process being killed) can show them straight
 * away while the sources warm up.
 *
 * Each card keeps the source it came from and when it stops being worth showing. Cards that go
 * stale in seconds (timers, the torch, now playing, battery) or can't be tapped without live data
 * are never stored. A cached card is replaced the moment its own source reports.
 *
 * Stored: id, score, type, and for each action its id, title, subtitle, description, intent (as an
 * intent: URI) and icon (resource, or a small PNG). Pending intents, click callbacks, extras and
 * buttons are not stored; a cached card taps through its plain intent until the live card arrives.
 *
 * Fold: the card's bold 2-row layout info ([GlanceBold.Info]: eyebrow, headline, support, progress,
 * visuals, visual style, numeric) is stored too, so a cached card renders in the bold layout
 * straight away. Text is kept as plain strings (spans are rebuilt by the view); "sample" is never
 * stored, it only exists while previewing.
 */
object GlanceCardCache {

    private const val TAG = "FoldGlance"
    private const val FILE_NAME = "fold_glance_cards_v1.json"
    private const val VERSION = 1
    private const val MAX_CARDS = 12
    private const val MAX_ICON_PX = 160

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE

    data class Entry(
        /** The data source's class name. */
        val source: String,
        val target: SmartspaceTarget,
        /** Wall clock time after which the card isn't shown. */
        val expiresAt: Long,
    )

    /** How long a card from [target] stays worth showing after it was last seen, or null to never cache it. */
    fun ttlFor(target: SmartspaceTarget): Long? {
        if (target.headerAction == null) return null
        if (target.id == "smartspaceSetup" || target.id == "dummyTarget") return null
        return when (target.featureType) {
            // Change by the second, or only make sense live.
            FeatureType.FEATURE_TIMER,
            FeatureType.FEATURE_STOPWATCH,
            FeatureType.FEATURE_CROSS_DEVICE_TIMER,
            FeatureType.FEATURE_FLASHLIGHT,
            FeatureType.FEATURE_MEDIA,
            FeatureType.FEATURE_MEDIA_RESUME,
            FeatureType.FEATURE_MEDIA_HEADS_UP,
            FeatureType.FEATURE_ONBOARDING,
            FeatureType.FEATURE_TIPS,
            FeatureType.FEATURE_CONSENT,
            -> null

            FeatureType.FEATURE_WEATHER -> 3 * HOUR
            FeatureType.FEATURE_WEATHER_ALERT,
            FeatureType.FEATURE_SEVERE_WEATHER_ALERT,
            -> 2 * HOUR
            // Countdowns and live scores: short, the live card corrects them within seconds anyway.
            FeatureType.FEATURE_CALENDAR,
            FeatureType.FEATURE_SPORTS,
            FeatureType.FEATURE_TIME_TO_LEAVE,
            FeatureType.FEATURE_ETA_MONITORING,
            FeatureType.FEATURE_FLIGHT,
            FeatureType.FEATURE_UPCOMING_ALARM,
            FeatureType.FEATURE_ALARM,
            -> 30 * MINUTE
            // Battery levels move on their own.
            FeatureType.FEATURE_PAIRED_DEVICE_STATE -> 15 * MINUTE
            else -> HOUR
        }
    }

    /** Reads the stored cards, dropping any that have expired. Blocking: call off the main thread. */
    @WorkerThread
    fun load(context: Context, now: Long = System.currentTimeMillis()): List<Entry> {
        val file = file(context)
        if (!file.exists()) return emptyList()
        return try {
            val root = JSONObject(file.readText())
            if (root.optInt("v") != VERSION) return emptyList()
            // Resource ids can move between builds: start clean after an update.
            if (root.optLong("build") != buildOf(context)) return emptyList()
            val cards = root.optJSONArray("cards") ?: return emptyList()
            buildList {
                for (i in 0 until cards.length()) {
                    val o = cards.optJSONObject(i) ?: continue
                    val expiresAt = o.optLong("expiresAt")
                    if (expiresAt <= now) continue
                    val target = readTarget(context, o.optJSONObject("target") ?: continue) ?: continue
                    add(Entry(o.optString("source"), target, expiresAt))
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Glance card cache unreadable: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    /** Writes [entries] (already filtered to cacheable, unexpired cards). Blocking: call off the main thread. */
    @WorkerThread
    fun save(context: Context, entries: List<Entry>) {
        try {
            val cards = JSONArray()
            entries.take(MAX_CARDS).forEach { entry ->
                val target = writeTarget(context, entry.target) ?: return@forEach
                cards.put(
                    JSONObject()
                        .put("source", entry.source)
                        .put("expiresAt", entry.expiresAt)
                        .put("target", target),
                )
            }
            val root = JSONObject().put("v", VERSION).put("savedAt", System.currentTimeMillis())
                .put("build", buildOf(context)).put("cards", cards)
            val file = file(context)
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString())
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Glance card cache not saved: ${e.javaClass.simpleName}")
        }
    }

    private fun file(context: Context) = File(context.noBackupFilesDir, FILE_NAME)

    @Suppress("DEPRECATION")
    private fun buildOf(context: Context): Long = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.lastUpdateTime xor info.versionCode.toLong()
    } catch (e: Exception) {
        0L
    }

    private fun writeTarget(context: Context, target: SmartspaceTarget): JSONObject? {
        val header = target.headerAction?.let { writeAction(context, it) } ?: return null
        return JSONObject()
            .put("id", target.id)
            .put("score", target.score.toDouble())
            .put("type", target.featureType.name)
            .put("header", header)
            .apply { target.baseAction?.let { writeAction(context, it) }?.let { put("base", it) } }
            // Fold: the bold 2-row layout's info (#20), so cached cards render bold on cold start.
            .apply { target.bold?.let { writeBold(context, it) }?.let { put("bold", it) } }
    }

    // Fold: GlanceBold.Info <-> JSON for the bold 2-row layout.
    private fun writeBold(context: Context, info: GlanceBold.Info): JSONObject? {
        val o = JSONObject()
        info.eyebrow?.let { o.put("eyebrow", it.toString()) }
        info.headline?.let { o.put("headline", it.toString()) }
        info.support?.let { o.put("support", it.toString()) }
        info.progress?.let { if (!it.isNaN()) o.put("progress", it.toDouble()) }
        if (info.visuals.isNotEmpty()) {
            val visuals = JSONArray()
            info.visuals.forEach { icon -> writeIcon(context, icon)?.let { visuals.put(it) } }
            if (visuals.length() > 0) o.put("visuals", visuals)
        }
        if (info.visualStyle != GlanceBold.VisualStyle.PLAIN) o.put("visualStyle", info.visualStyle.name)
        if (info.numeric) o.put("numeric", true)
        return o
    }

    private fun readBold(o: JSONObject): GlanceBold.Info {
        val visuals = o.optJSONArray("visuals")?.let { arr ->
            buildList { for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { readIcon(it) }?.let { add(it) } }
        } ?: emptyList()
        return GlanceBold.Info(
            eyebrow = if (o.has("eyebrow")) o.optString("eyebrow") else null,
            headline = if (o.has("headline")) o.optString("headline") else null,
            support = if (o.has("support")) o.optString("support") else null,
            progress = if (o.has("progress")) o.optDouble("progress").toFloat().coerceIn(0f, 1f) else null,
            visuals = visuals,
            visualStyle = runCatching { GlanceBold.VisualStyle.valueOf(o.optString("visualStyle")) }
                .getOrDefault(GlanceBold.VisualStyle.PLAIN),
            numeric = o.optBoolean("numeric", false),
        )
    }

    private fun readTarget(context: Context, o: JSONObject): SmartspaceTarget? {
        val header = o.optJSONObject("header")?.let { readAction(context, it) } ?: return null
        val type = runCatching { FeatureType.valueOf(o.optString("type")) }.getOrNull() ?: return null
        return SmartspaceTarget(
            id = o.optString("id").ifEmpty { return null },
            headerAction = header,
            baseAction = o.optJSONObject("base")?.let { readAction(context, it) },
            score = o.optDouble("score", 0.0).toFloat(),
            featureType = type,
            // Fold: restore the bold 2-row info (#20).
            bold = o.optJSONObject("bold")?.let { readBold(it) },
        )
    }

    private fun writeAction(context: Context, action: SmartspaceAction): JSONObject {
        val o = JSONObject()
            .put("id", action.id)
            .put("title", action.title.toString())
        action.subtitle?.let { o.put("subtitle", it.toString()) }
        action.contentDescription?.let { o.put("cd", it.toString()) }
        action.intent?.let { intent ->
            runCatching { intent.toUri(Intent.URI_INTENT_SCHEME) }.getOrNull()?.let { o.put("intent", it) }
        }
        action.icon?.let { writeIcon(context, it) }?.let { o.put("icon", it) }
        return o
    }

    private fun readAction(context: Context, o: JSONObject): SmartspaceAction? {
        val id = o.optString("id").ifEmpty { return null }
        return SmartspaceAction(
            id = id,
            icon = o.optJSONObject("icon")?.let { readIcon(it) },
            title = o.optString("title"),
            subtitle = if (o.has("subtitle")) o.optString("subtitle") else null,
            contentDescription = if (o.has("cd")) o.optString("cd") else null,
            intent = o.optString("intent").takeIf { it.isNotEmpty() }?.let { uri ->
                runCatching { Intent.parseUri(uri, Intent.URI_INTENT_SCHEME) }.getOrNull()
            },
        )
    }

    private fun writeIcon(context: Context, icon: Icon): JSONObject? = try {
        when (icon.type) {
            Icon.TYPE_RESOURCE -> JSONObject().put("pkg", icon.resPackage).put("res", icon.resId)
            Icon.TYPE_URI -> JSONObject().put("uri", icon.uri.toString())
            else -> {
                // Bitmaps (the weather icon, card art): a small PNG.
                val drawable = icon.loadDrawable(context)
                val bitmap = when {
                    drawable is BitmapDrawable && drawable.bitmap != null -> drawable.bitmap
                    drawable != null && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0 -> {
                        val b = Bitmap.createBitmap(drawable.intrinsicWidth, drawable.intrinsicHeight, Bitmap.Config.ARGB_8888)
                        drawable.setBounds(0, 0, b.width, b.height)
                        drawable.draw(Canvas(b))
                        b
                    }
                    else -> null
                }
                bitmap?.let { b ->
                    val scale = minOf(1f, MAX_ICON_PX.toFloat() / maxOf(b.width, b.height))
                    val small = if (scale < 1f) {
                        Bitmap.createScaledBitmap(b, maxOf(1, (b.width * scale).toInt()), maxOf(1, (b.height * scale).toInt()), true)
                    } else {
                        b
                    }
                    val out = ByteArrayOutputStream()
                    small.compress(Bitmap.CompressFormat.PNG, 100, out)
                    JSONObject().put("png", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    private fun readIcon(o: JSONObject): Icon? = try {
        when {
            o.has("png") -> {
                val bytes = Base64.decode(o.getString("png"), Base64.NO_WRAP)
                Icon.createWithData(bytes, 0, bytes.size)
            }
            o.has("res") -> Icon.createWithResource(o.getString("pkg"), o.getInt("res"))
            o.has("uri") -> Icon.createWithContentUri(o.getString("uri"))
            else -> null
        }
    } catch (e: Exception) {
        null
    }
}
