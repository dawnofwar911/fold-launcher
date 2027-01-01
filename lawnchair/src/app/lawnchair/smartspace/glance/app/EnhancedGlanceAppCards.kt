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

import android.app.PendingIntent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.util.Log
import androidx.core.os.BundleCompat
import app.lawnchair.smartspace.glance.GlanceBold
import app.lawnchair.smartspace.glance.GlanceButton
import app.lawnchair.smartspace.glance.GlanceButtonRoles
import app.lawnchair.smartspace.glance.GlanceButtons
import app.lawnchair.smartspace.glance.GlanceCountdown
import app.lawnchair.smartspace.glance.GlanceSubtitle
import app.lawnchair.smartspace.glance.wide.GlanceWideBundles
import app.lawnchair.smartspace.glance.wide.GlanceWideModel
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceTarget
import dev.dawnofwar911.core.protocol.GlanceBundles
import dev.dawnofwar911.core.protocol.GlanceWide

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
    private const val KEY_RANK = "rank"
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

    // Subtitle parts (EG 2026-12-31, additive, API stays 2): the subtitle / support line as whole
    // parts, each {text, short?, priority}, that Origami fits to its own width (docs/ENHANCED_APPS.md).
    const val KEY_SUBTITLE_PARTS = "subtitleParts"
    const val KEY_SUPPORT_PARTS = "supportParts"
    private const val KEY_PART_TEXT = "text"
    private const val KEY_PART_SHORT = "short"
    private const val KEY_PART_PRIORITY = "priority"

    /** More than a line ever needs; anything past it is dropped. */
    private const val MAX_PARTS = 8

    // Header action only: a running timer's title with the time left as %s, and when it ends
    // (keys from core's GlanceBundles).

    /** Where the 1-row ticker reads them on SmartspaceAction.extras (BcSmartspaceCard). */
    const val EXTRA_TITLE_FORMAT = "origami.titleFormat"
    const val EXTRA_COUNTDOWN_ENDS_AT = "origami.countdownEndsAt"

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

    // Timer action buttons (EG 1 Jan 2027, glance-nightly 235, additive, API stays 2): the one
    // button to press (a ringing timer's Stop) and what a phone timer button does. Local here for
    // now; they could move to origami-core's GlanceBundles later (docs/ENHANCED_APPS.md).
    const val KEY_PRIMARY = "primary"
    const val KEY_ROLE = "role"

    /** A button's legacy action id (its index), for providers from before v1 final that send no button id. */
    private const val LEGACY_BUTTON_PREFIX = "button:"

    /** Action ids performAction understands for a card's own taps. */
    const val ACTION_HEADER = "header"
    const val ACTION_BASE = "base"

    /** More than a launcher pages through; anything past it is dropped. */
    private const val MAX_TARGETS = 30

    class Feed(
        val version: Int,
        val generation: Long,
        val targets: List<SmartspaceTarget>,
        val skipped: Int,
        // glance-wide v1: the feed-level wide payload (layouts per surface), or null
        val wide: GlanceWideModel.Feed? = null,
    )

    /** Prefix of every card id Origami keeps for the app's cards (and of the tile ids it names). */
    const val ID_PREFIX = "egapp:"

    /**
     * Reads a getTargets() Bundle, keeping the app's order (section 6: authoritative). [tap] runs a
     * card's header/base tap: the launcher sends the card's PendingIntent itself and falls back to
     * the app (performActionWithOptions / performAction) when that fails.
     */
    fun parse(
        feed: Bundle,
        classLoader: ClassLoader,
        tap: (targetId: String, actionId: String, pendingIntent: PendingIntent?) -> Unit,
    ): Feed {
        feed.classLoader = classLoader
        val version = feed.getInt(KEY_VERSION, 0)
        val generation = feed.getLong(KEY_GENERATION, -1L)
        val raw = runCatching { BundleCompat.getParcelableArrayList(feed, KEY_TARGETS, Bundle::class.java) }
            .getOrNull()
            .orEmpty()
        var skipped = 0
        val targets = ArrayList<SmartspaceTarget>(raw.size.coerceAtMost(MAX_TARGETS))
        for ((index, bundle) in raw.withIndex()) {
            if (targets.size >= MAX_TARGETS) break
            val target = runCatching { bundle?.let { toTarget(it, index, classLoader, tap) } }
                .onFailure { Log.w(EnhancedGlanceAppClient.TAG, "enhanced-app: skipped a card that couldn't be read", it) }
                .getOrNull()
            if (target == null) skipped++ else targets += target
        }
        // The list is already in rank order; a stable sort by rank only guards against a provider
        // whose ranks and list order disagree. Scores are kept as sent and never re-ranked by.
        // glance-wide v1 (docs/contracts/glance-wide-v1.md): read leniently, never fails the cards
        val wide = runCatching { GlanceWideModel.parseFeed(GlanceWideBundles.tree(feed.getBundle(GlanceWide.KEY_WIDE), classLoader)) }
            .onFailure { Log.w(EnhancedGlanceAppClient.TAG, "wide: couldn't read the wide payload", it) }
            .getOrNull()
        return Feed(version, generation, targets.sortedBy { it.rank }, skipped, wide)
    }

    private fun toTarget(
        b: Bundle,
        index: Int,
        classLoader: ClassLoader,
        tap: (String, String, PendingIntent?) -> Unit,
    ): SmartspaceTarget? {
        b.classLoader = classLoader
        val id = b.getString(KEY_ID)?.takeIf { it.isNotEmpty() } ?: return null
        val featureType = b.getString(KEY_FEATURE_TYPE)
            ?.let { name -> runCatching { SmartspaceTarget.FeatureType.valueOf(name) }.getOrNull() }
            ?: SmartspaceTarget.FeatureType.FEATURE_UNDEFINED
        return SmartspaceTarget(
            // Namespaced so the app's cards never share an id with a built-in card
            id = "$ID_PREFIX$id",
            headerAction = b.bundle(KEY_HEADER_ACTION, classLoader)?.let { toAction(it, id, ACTION_HEADER, tap) },
            baseAction = b.bundle(KEY_BASE_ACTION, classLoader)?.let { toAction(it, id, ACTION_BASE, tap) },
            score = b.getFloat(KEY_SCORE, 0f).takeIf { !it.isNaN() } ?: 0f,
            featureType = featureType,
            bold = b.bundle(KEY_BOLD, classLoader)?.let(::toBold),
            glanceButtons = toButtons(b, id, classLoader),
            // v1 final sends "rank" (= its index); an older build's list order is its order too.
            rank = if (b.containsKey(KEY_RANK)) b.getInt(KEY_RANK, index) else index,
            wide = runCatching { toWide(b, classLoader) }.getOrNull(),
        )
    }

    /** glance-wide v1: the card's panel and tile; its tile ids namespaced like the card ids. */
    private fun toWide(b: Bundle, classLoader: ClassLoader): GlanceWideModel.CardWide? {
        val tree = GlanceWideBundles.tree(b.bundle(GlanceWide.KEY_WIDE, classLoader), classLoader) ?: return null
        val wide = GlanceWideModel.parseCard(tree) ?: return null
        return wide.copy(tileIds = wide.tileIds.map { "$ID_PREFIX$it" })
    }

    private fun toAction(
        a: Bundle,
        targetId: String,
        fallbackActionId: String,
        tap: (String, String, PendingIntent?) -> Unit,
    ): SmartspaceAction {
        val pendingIntent = runCatching { BundleCompat.getParcelable(a, KEY_PENDING_INTENT, PendingIntent::class.java) }.getOrNull()
        val actionId = a.getString(KEY_ID)?.takeIf { it.isNotEmpty() } ?: fallbackActionId
        // The 1-row title ticks from these (section 4); only on the header and only both together.
        val format = if (fallbackActionId == ACTION_HEADER) runCatching { a.getString(GlanceBundles.KEY_TITLE_FORMAT) }.getOrNull() else null
        val endsAt = if (format != null) a.epoch(GlanceBundles.KEY_COUNTDOWN_ENDS_AT) else null
        val extras = if (format != null && endsAt != null && GlanceCountdown.isValidFormat(format)) {
            Bundle().apply {
                putString(EXTRA_TITLE_FORMAT, format)
                putLong(EXTRA_COUNTDOWN_ENDS_AT, endsAt)
            }
        } else {
            null
        }
        // With parts, the subtitle is the full line (every part in full) and the launcher fits it;
        // the pre-fitted plain "subtitle" EG also sends is ignored. Without parts, as before.
        val subtitleParts = parts(a, KEY_SUBTITLE_PARTS)
        return SmartspaceAction(
            id = actionId,
            icon = runCatching { BundleCompat.getParcelable(a, KEY_ICON, Icon::class.java) }.getOrNull(),
            title = a.charSequence(KEY_TITLE) ?: "",
            subtitle = subtitleParts?.let(GlanceSubtitle::join) ?: a.charSequence(KEY_SUBTITLE),
            subtitleParts = subtitleParts,
            contentDescription = a.charSequence(KEY_CONTENT_DESCRIPTION),
            // The tap sends the app's PendingIntent from the launcher (we are in front) with the
            // background-activity-start opt-in, and asks the app to run it (performActionWithOptions,
            // then performAction) only if that send fails. No PendingIntent: no tap.
            onClick = pendingIntent?.let { pi -> Runnable { tap(targetId, actionId, pi) } },
            extras = extras,
        )
    }

    private fun toBold(b: Bundle): GlanceBold.Info = GlanceBold.Info(
        eyebrow = b.charSequence(KEY_EYEBROW),
        headline = b.charSequence(KEY_HEADLINE),
        support = parts(b, KEY_SUPPORT_PARTS)?.let(GlanceSubtitle::join) ?: b.charSequence(KEY_SUPPORT),
        supportParts = parts(b, KEY_SUPPORT_PARTS),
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

    private fun toButtons(b: Bundle, targetId: String, classLoader: ClassLoader): List<GlanceButton> {
        val raw = runCatching { BundleCompat.getParcelableArrayList(b, KEY_BUTTONS, Bundle::class.java) }.getOrNull()
            ?: return emptyList()
        return raw.withIndex().mapNotNull { (index, button) ->
            button ?: return@mapNotNull null
            button.classLoader = classLoader
            val label = button.getString(KEY_LABEL)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url = button.getString(KEY_URL)?.takeIf { it.length <= GlanceButtons.MAX_URL }
            // v1 final: every button has a stable id and the app presses it (performAction), house
            // Cast / Home Assistant buttons included. A pre-final provider sends none: a house button
            // (no url) is then addressed by its legacy index, and a posted button keeps its url POST.
            val buttonId = button.getString(KEY_ID)?.takeIf { it.isNotEmpty() }
                ?: if (url == null) "$LEGACY_BUTTON_PREFIX$index" else null
            GlanceButton(
                label = label.take(GlanceButtons.MAX_LABEL),
                url = url?.takeIf { buttonId == null },
                confirm = button.getBoolean(KEY_CONFIRM, false),
                appButton = buttonId?.let { GlanceButton.AppButton(targetId = targetId, id = it) },
                primary = runCatching { button.getBoolean(KEY_PRIMARY, false) }.getOrDefault(false),
                role = GlanceButtonRoles.parse(runCatching { button.getString(KEY_ROLE) }.getOrNull()),
            )
        }.take(GlanceButtons.MAX_BUTTONS)
    }

    /** A subtitleParts / supportParts list, or null when absent, empty or unreadable (a blank part is skipped). */
    private fun parts(b: Bundle, key: String): List<GlanceSubtitle.Part>? {
        val raw = runCatching { BundleCompat.getParcelableArrayList(b, key, Bundle::class.java) }.getOrNull() ?: return null
        return raw.asSequence()
            .filterNotNull()
            .mapNotNull { p ->
                runCatching {
                    p.classLoader = b.classLoader
                    GlanceSubtitle.part(
                        p.charSequence(KEY_PART_TEXT),
                        p.charSequence(KEY_PART_SHORT),
                        p.getInt(KEY_PART_PRIORITY, GlanceSubtitle.MEDIUM),
                    )
                }.getOrNull()
            }
            .take(MAX_PARTS)
            .toList()
            .takeIf { it.isNotEmpty() }
    }

    private fun Bundle.bundle(key: String, classLoader: ClassLoader): Bundle? =
        runCatching { getBundle(key) }.getOrNull()?.also { it.classLoader = classLoader }

    private fun Bundle.charSequence(key: String): CharSequence? = runCatching { getCharSequence(key) }.getOrNull()

    private fun Bundle.epoch(key: String): Long? = if (containsKey(key)) getLong(key, 0L).takeIf { it > 0L } else null
}
