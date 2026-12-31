/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.smartspace.glance.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Log
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceSubtitle
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Origami: the last cards Enhanced Glance sent, kept on disk so a launcher cold start draws them at
 * once instead of a blank Glance while the app binds (0.5-4 s; gap list #6). Drawn untappable (no
 * PendingIntents survive a restart) and replaced as soon as the app answers, or dropped when it
 * can't be used. Text is kept plain (spans are dropped); resource icons by package and id, other
 * icons as small PNGs. Older than [MAX_AGE_MS] is ignored.
 */
internal class EnhancedGlanceCardCache(private val context: Context) {
    private val file = File(context.noBackupFilesDir, FILE)

    fun save(targets: List<SmartspaceTarget>) {
        runCatching {
            val arr = JSONArray()
            targets.forEach { arr.put(toJson(it)) }
            val json = JSONObject().put("v", VERSION).put("savedAt", System.currentTimeMillis()).put("targets", arr)
            val tmp = File(file.parentFile, "$FILE.tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }.onFailure { Log.w(TAG, "enhanced-app: couldn't cache the cards", it) }
    }

    fun load(now: Long = System.currentTimeMillis()): List<SmartspaceTarget>? = runCatching {
        if (!file.isFile) return null
        val json = JSONObject(file.readText())
        if (json.optInt("v") != VERSION) return null
        if (now - json.optLong("savedAt") > MAX_AGE_MS) return null
        val arr = json.getJSONArray("targets")
        (0 until arr.length()).mapNotNull { i -> runCatching { fromJson(arr.getJSONObject(i), now) }.getOrNull() }
            .takeIf { it.isNotEmpty() }
    }.onFailure { Log.w(TAG, "enhanced-app: cached cards unreadable", it) }.getOrNull()

    fun clear() {
        file.delete()
    }

    private fun toJson(t: SmartspaceTarget): JSONObject = JSONObject()
        .put("id", t.id)
        .put("featureType", t.featureType.name)
        .put("score", t.score.toDouble())
        .putOpt("rank", t.rank)
        .putOpt("header", t.headerAction?.let(::actionJson))
        .putOpt("base", t.baseAction?.let(::actionJson))
        .putOpt("bold", t.bold?.let(::boldJson))

    private fun actionJson(a: SmartspaceAction): JSONObject = JSONObject()
        .put("id", a.id)
        .put("title", a.title.toString())
        .putOpt("subtitle", a.subtitle?.toString())
        .putOpt("subtitleParts", a.subtitleParts?.let(::partsJson))
        .putOpt("cd", a.contentDescription?.toString())
        .putOpt("icon", a.icon?.let(::iconJson))
        .putOpt("titleFormat", a.extras?.getString(EnhancedGlanceAppCards.EXTRA_TITLE_FORMAT))
        .putOpt("countdownEndsAt", a.extras?.takeIf { it.containsKey(EnhancedGlanceAppCards.EXTRA_COUNTDOWN_ENDS_AT) }?.getLong(EnhancedGlanceAppCards.EXTRA_COUNTDOWN_ENDS_AT))

    private fun boldJson(b: GlanceBold.Info): JSONObject = JSONObject()
        .putOpt("eyebrow", b.eyebrow?.toString())
        .putOpt("headline", b.headline?.toString())
        .putOpt("support", b.support?.toString())
        .putOpt("supportParts", b.supportParts?.let(::partsJson))
        .putOpt("progress", b.progress?.toDouble())
        .put("visuals", JSONArray().apply { b.visuals.mapNotNull(::iconJson).forEach { put(it) } })
        .put("visualStyle", b.visualStyle.name)
        .put("numeric", b.numeric)
        .putOpt("countdownEndsAt", b.countdownEndsAt)
        .putOpt("progressStartAt", b.progressStartAt)
        .putOpt("progressEndAt", b.progressEndAt)

    private fun partsJson(parts: List<GlanceSubtitle.Part>): JSONArray = JSONArray().apply {
        parts.forEach { p -> put(JSONObject().put("text", p.text).putOpt("short", p.short).put("priority", p.priority)) }
    }

    private fun parts(a: JSONArray?): List<GlanceSubtitle.Part>? = a?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { o ->
                GlanceSubtitle.part(o.optString("text"), o.optString("short").takeIf { o.has("short") }, o.optInt("priority", GlanceSubtitle.MEDIUM))
            }
        }.takeIf { it.isNotEmpty() }
    }

    private fun iconJson(icon: Icon): JSONObject? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && icon.type == Icon.TYPE_RESOURCE) {
            return JSONObject().put("res", icon.resPackage).put("id", icon.resId)
        }
        val drawable = icon.loadDrawable(context) ?: return null
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: ICON_PX
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: ICON_PX
        val scale = minOf(1f, ICON_PX.toFloat() / maxOf(w, h))
        val bw = (w * scale).toInt().coerceAtLeast(1)
        val bh = (h * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, bw, bh)
        drawable.draw(Canvas(bitmap))
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        JSONObject().put("png", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }.getOrNull()

    private fun icon(o: JSONObject?): Icon? = runCatching {
        when {
            o == null -> null
            o.has("res") -> Icon.createWithResource(o.getString("res"), o.getInt("id"))
            o.has("png") -> Base64.decode(o.getString("png"), Base64.NO_WRAP).let { Icon.createWithData(it, 0, it.size) }
            else -> null
        }
    }.getOrNull()

    private fun fromJson(o: JSONObject, now: Long): SmartspaceTarget = SmartspaceTarget(
        id = o.getString("id"),
        headerAction = o.optJSONObject("header")?.let { action(it, now) },
        baseAction = o.optJSONObject("base")?.let { action(it, now) },
        score = o.optDouble("score", 0.0).toFloat(),
        featureType = runCatching { SmartspaceTarget.FeatureType.valueOf(o.getString("featureType")) }
            .getOrDefault(SmartspaceTarget.FeatureType.FEATURE_UNDEFINED),
        bold = o.optJSONObject("bold")?.let(::bold),
        rank = if (o.has("rank")) o.getInt("rank") else null,
    )

    private fun action(o: JSONObject, now: Long): SmartspaceAction {
        val endsAt = if (o.has("countdownEndsAt")) o.getLong("countdownEndsAt") else null
        val format = o.optString("titleFormat").takeIf { o.has("titleFormat") }
        val extras = if (format != null && endsAt != null && endsAt > now) {
            Bundle().apply {
                putString(EnhancedGlanceAppCards.EXTRA_TITLE_FORMAT, format)
                putLong(EnhancedGlanceAppCards.EXTRA_COUNTDOWN_ENDS_AT, endsAt)
            }
        } else {
            null
        }
        return SmartspaceAction(
            id = o.getString("id"),
            icon = icon(o.optJSONObject("icon")),
            title = o.optString("title"),
            subtitle = o.optString("subtitle").takeIf { o.has("subtitle") },
            subtitleParts = parts(o.optJSONArray("subtitleParts")),
            contentDescription = o.optString("cd").takeIf { o.has("cd") },
            extras = extras,
        )
    }

    private fun bold(o: JSONObject): GlanceBold.Info {
        val visuals = o.optJSONArray("visuals")
        return GlanceBold.Info(
            eyebrow = o.optString("eyebrow").takeIf { o.has("eyebrow") },
            headline = o.optString("headline").takeIf { o.has("headline") },
            support = o.optString("support").takeIf { o.has("support") },
            supportParts = parts(o.optJSONArray("supportParts")),
            progress = if (o.has("progress")) o.getDouble("progress").toFloat() else null,
            visuals = if (visuals == null) emptyList() else (0 until visuals.length()).mapNotNull { icon(visuals.optJSONObject(it)) },
            visualStyle = runCatching { GlanceBold.VisualStyle.valueOf(o.getString("visualStyle")) }.getOrDefault(GlanceBold.VisualStyle.PLAIN),
            numeric = o.optBoolean("numeric"),
            countdownEndsAt = if (o.has("countdownEndsAt")) o.getLong("countdownEndsAt") else null,
            progressStartAt = if (o.has("progressStartAt")) o.getLong("progressStartAt") else null,
            progressEndAt = if (o.has("progressEndAt")) o.getLong("progressEndAt") else null,
        )
    }

    companion object {
        private const val TAG = EnhancedGlanceAppClient.TAG
        private const val FILE = "origami_eg_cards_v1.json"
        private const val VERSION = 1
        private const val ICON_PX = 160
        const val MAX_AGE_MS = 12 * 60 * 60_000L
    }
}
