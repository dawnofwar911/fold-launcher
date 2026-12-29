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

import android.app.ActivityOptions
import android.app.PendingIntent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.os.BundleCompat
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceButton
import app.lawnchair.smartspace.glance.GlanceButtons
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget

/**
 * Origami: the Enhanced Glance app's cards (launcher API v1, docs/LAUNCHER_API.md in the
 * enhanced-glance repo) turned into Origami's own SmartspaceTarget / SmartspaceAction /
 * GlanceBold.Info / GlanceButton, so the existing pager, 2-row bold layout, crests, progress,
 * countdowns, buttons and pips draw them unchanged.
 *
 * Parsing is defensive: unknown keys are ignored (the schema only ever gains keys), a card that
 * can't be read is skipped rather than failing the whole feed, and wrong types read as absent.
 */
internal object EnhancedGlanceAppCards {
    // Feed
    const val KEY_VERSION = "version"
    const val KEY_GENERATION = "generation"
    const val KEY_TARGETS = "targets"

    // Target
    private const val KEY_ID = "id"
    private const val KEY_SCORE = "score"
    private const val KEY_FEATURE_TYPE = "featureType"
    private const val KEY_HEADER_ACTION = "headerAction"
    private const val KEY_BASE_ACTION = "baseAction"
    private const val KEY_BOLD = "bold"
    private const val KEY_BUTTONS = "glanceButtons"

    // Action
    private const val KEY_ICON = "icon"
    private const val KEY_TITLE = "title"
    private const val KEY_SUBTITLE = "subtitle"
    private const val KEY_CONTENT_DESCRIPTION = "contentDescription"
    private const val KEY_PENDING_INTENT = "pendingIntent"

    // Bold
    private const val KEY_EYEBROW = "eyebrow"
    private const val KEY_HEADLINE = "headline"
    private const val KEY_SUPPORT = "support"
    private const val KEY_PROGRESS = "progress"
    private const val KEY_VISUALS = "visuals"
    private const val KEY_VISUAL_STYLE = "visualStyle"
    private const val KEY_NUMERIC = "numeric"
    private const val KEY_COUNTDOWN_ENDS_AT = "countdownEndsAt"
    private const val KEY_PROGRESS_START_AT = "progressStartAt"
    private const val KEY_PROGRESS_END_AT = "progressEndAt"

    // Button
    private const val KEY_LABEL = "label"
    private const val KEY_URL = "url"
    private const val KEY_CONFIRM = "confirm"

    /** Action ids performAction understands for a card's own taps. */
    const val ACTION_HEADER = "header"
    const val ACTION_BASE = "base"

    /** More than a launcher pages through; anything past it is dropped. */
    private const val MAX_TARGETS = 30

    class Feed(val version: Int, val generation: Long, val targets: List<SmartspaceTarget>, val skipped: Int)

    /**
     * Reads a getTargets() Bundle. [performAction] is the fallback a tap uses when the card's
     * PendingIntent can't be sent (the app cancelled it, or Android refused the launch).
     */
    fun parse(
        feed: Bundle,
        classLoader: ClassLoader,
        performAction: (targetId: String, actionId: String) -> Unit,
    ): Feed {
        feed.classLoader = classLoader
        val version = feed.getInt(KEY_VERSION, 0)
        val generation = feed.getLong(KEY_GENERATION, -1L)
        val raw = runCatching { BundleCompat.getParcelableArrayList(feed, KEY_TARGETS, Bundle::class.java) }
            .getOrNull()
            .orEmpty()
        var skipped = 0
        val targets = ArrayList<SmartspaceTarget>(raw.size.coerceAtMost(MAX_TARGETS))
        for (bundle in raw) {
            if (targets.size >= MAX_TARGETS) break
            val target = runCatching { bundle?.let { toTarget(it, classLoader, performAction) } }
                .onFailure { Log.w(EnhancedGlanceAppClient.TAG, "enhanced-app: skipped a card that couldn't be read", it) }
                .getOrNull()
            if (target == null) skipped++ else targets += target
        }
        return Feed(version, generation, targets, skipped)
    }

    private fun toTarget(
        b: Bundle,
        classLoader: ClassLoader,
        performAction: (String, String) -> Unit,
    ): SmartspaceTarget? {
        b.classLoader = classLoader
        val id = b.getString(KEY_ID)?.takeIf { it.isNotEmpty() } ?: return null
        val featureType = b.getString(KEY_FEATURE_TYPE)
            ?.let { name -> runCatching { SmartspaceTarget.FeatureType.valueOf(name) }.getOrNull() }
            ?: SmartspaceTarget.FeatureType.FEATURE_UNDEFINED
        return SmartspaceTarget(
            // Namespaced so the app's cards never share an id with a built-in card
            id = "egapp:$id",
            headerAction = b.bundle(KEY_HEADER_ACTION, classLoader)?.let { toAction(it, id, ACTION_HEADER, performAction) },
            baseAction = b.bundle(KEY_BASE_ACTION, classLoader)?.let { toAction(it, id, ACTION_BASE, performAction) },
            score = b.getFloat(KEY_SCORE, 0f).takeIf { !it.isNaN() } ?: 0f,
            featureType = featureType,
            bold = b.bundle(KEY_BOLD, classLoader)?.let(::toBold),
            glanceButtons = toButtons(b, classLoader),
        )
    }

    private fun toAction(
        a: Bundle,
        targetId: String,
        fallbackActionId: String,
        performAction: (String, String) -> Unit,
    ): SmartspaceAction {
        val pendingIntent = runCatching { BundleCompat.getParcelable(a, KEY_PENDING_INTENT, PendingIntent::class.java) }.getOrNull()
        val actionId = a.getString(KEY_ID)?.takeIf { it.isNotEmpty() } ?: fallbackActionId
        return SmartspaceAction(
            id = actionId,
            icon = runCatching { BundleCompat.getParcelable(a, KEY_ICON, Icon::class.java) }.getOrNull(),
            title = a.charSequence(KEY_TITLE) ?: "",
            subtitle = a.charSequence(KEY_SUBTITLE),
            contentDescription = a.charSequence(KEY_CONTENT_DESCRIPTION),
            // The tap sends the app's PendingIntent from the launcher (we are in front), and asks the
            // app to run it itself (performAction) only if that send fails. No PendingIntent: no tap.
            onClick = pendingIntent?.let { pi ->
                Runnable {
                    val sent = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                            )
                            pi.send(null, 0, null, null, null, null, options.toBundle())
                        } else {
                            pi.send()
                        }
                    }
                    if (sent.isFailure) {
                        Log.w(EnhancedGlanceAppClient.TAG, "enhanced-app: tap PendingIntent failed, asking the app ($targetId/$fallbackActionId)", sent.exceptionOrNull())
                        performAction(targetId, fallbackActionId)
                    }
                }
            },
        )
    }

    private fun toBold(b: Bundle): GlanceBold.Info = GlanceBold.Info(
        eyebrow = b.charSequence(KEY_EYEBROW),
        headline = b.charSequence(KEY_HEADLINE),
        support = b.charSequence(KEY_SUPPORT),
        progress = if (b.containsKey(KEY_PROGRESS)) b.getFloat(KEY_PROGRESS, Float.NaN).takeIf { !it.isNaN() }?.coerceIn(0f, 1f) else null,
        visuals = runCatching { BundleCompat.getParcelableArrayList(b, KEY_VISUALS, Icon::class.java) }
            .getOrNull()
            .orEmpty()
            .filterNotNull()
            .take(2),
        visualStyle = b.getString(KEY_VISUAL_STYLE)
            ?.let { name -> runCatching { GlanceBold.VisualStyle.valueOf(name) }.getOrNull() }
            ?: GlanceBold.VisualStyle.PLAIN,
        numeric = b.getBoolean(KEY_NUMERIC, false),
        countdownEndsAt = b.epoch(KEY_COUNTDOWN_ENDS_AT),
        progressStartAt = b.epoch(KEY_PROGRESS_START_AT),
        progressEndAt = b.epoch(KEY_PROGRESS_END_AT),
    )

    private fun toButtons(b: Bundle, classLoader: ClassLoader): List<GlanceButton> {
        val raw = runCatching { BundleCompat.getParcelableArrayList(b, KEY_BUTTONS, Bundle::class.java) }.getOrNull()
            ?: return emptyList()
        return raw.mapNotNull { button ->
            button ?: return@mapNotNull null
            button.classLoader = classLoader
            val label = button.getString(KEY_LABEL)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            GlanceButton(
                label = label.take(GlanceButtons.MAX_LABEL),
                url = button.getString(KEY_URL)?.takeIf { it.length <= GlanceButtons.MAX_URL },
                confirm = button.getBoolean(KEY_CONFIRM, false),
            )
        }.take(GlanceButtons.MAX_BUTTONS)
    }

    private fun Bundle.bundle(key: String, classLoader: ClassLoader): Bundle? =
        runCatching { getBundle(key) }.getOrNull()?.also { it.classLoader = classLoader }

    private fun Bundle.charSequence(key: String): CharSequence? = runCatching { getCharSequence(key) }.getOrNull()

    private fun Bundle.epoch(key: String): Long? = if (containsKey(key)) getLong(key, 0L).takeIf { it > 0L } else null
}
