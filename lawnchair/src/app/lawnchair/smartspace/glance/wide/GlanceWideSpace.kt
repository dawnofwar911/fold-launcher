/*
 * Copyright (C) 2027 dawnofwar911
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

package app.lawnchair.smartspace.glance.wide

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Origami (2 Jan 2027, Enhanced Glance PR #61): how the wide At a Glance uses the room it has.
 * Pure, unit tested (GlanceWideSpaceTest).
 *
 * Before, the panel's text was a fixed 11-22 sp whatever the Glance's height, so on a 2- or 3-row
 * Glance it sat small in the middle of a big empty box; the card beside it stayed the 1-row card
 * (one small line, a large gap above the pips) on a 1-row wide Glance; a single timer row was a
 * small trailing countdown; a player card drew no panel at all. (The card hand-off, item 6, is
 * GlancePagerMotion.handOffWanted, #131.)
 */
object GlanceWideSpace {

    /** Panel height where the text is its base size, and where it reaches [MAX_SCALE]. */
    const val BASE_HEIGHT_DP = 88f
    const val FULL_HEIGHT_DP = 236f
    const val MAX_SCALE = 1.4f

    /** Steps the scale snaps to, so a few dp of difference never rebuilds the panel. */
    private const val SCALE_STEP = 0.05f

    /** The card shows the bold 2-row layout from this hero height up (when the block fits). */
    const val BOLD_MIN_HERO_DP = 80f

    /** Gap between the bold block and the pips in the wide Glance (the 2-row Glance keeps 8 dp). */
    const val WIDE_PIP_GAP_DP = 4f

    /**
     * Text scale for a panel [heightDp] tall: 1.0 up to 88 dp (a 1-row Glance), growing evenly to
     * 1.4 at 236 dp (2 rows on the Fold's inner screen) and staying there, snapped to 0.05 steps.
     */
    @JvmStatic
    fun panelScale(heightDp: Float): Float {
        if (heightDp.isNaN() || heightDp <= BASE_HEIGHT_DP) return 1f
        val t = ((heightDp - BASE_HEIGHT_DP) / (FULL_HEIGHT_DP - BASE_HEIGHT_DP)).coerceIn(0f, 1f)
        val raw = 1f + t * (MAX_SCALE - 1f)
        return ((raw / SCALE_STEP).roundToInt() * SCALE_STEP).coerceIn(1f, MAX_SCALE)
    }

    /** The bold block's slots, in px, as laid out (see [squeezeBold]). */
    data class BoldSlots(val eyebrow: Int, val headline: Int, val progress: Int, val support: Int, val buttons: Int) {
        val total get() = eyebrow + headline + progress + support + buttons
    }

    /**
     * The bold block's slots squeezed into [limit] px of slot room (the block's height less its
     * padding and the gap under the eyebrow). Order, each only as far as needed: the headline gives
     * way first, down to [headlineMin]; then an empty progress track ([progressShown] false) is
     * dropped; then the eyebrow and supporting lines shrink to their text ([eyebrowMin],
     * [supportMin]). Buttons never shrink. What still doesn't fit is left to the caller (the card
     * then stays the 1-row card, see [boldFits]).
     */
    @JvmStatic
    fun squeezeBold(
        limit: Int,
        wanted: BoldSlots,
        headlineMin: Int,
        progressShown: Boolean,
        eyebrowMin: Int,
        supportMin: Int,
    ): BoldSlots {
        var s = wanted
        var over = s.total - limit
        if (over <= 0) return s
        val headline = max(headlineMin, s.headline - over)
        over -= s.headline - headline
        s = s.copy(headline = headline)
        if (over <= 0) return s
        if (!progressShown && s.progress > 0) {
            over -= s.progress
            s = s.copy(progress = 0)
            if (over <= 0) return s
        }
        val eyebrowCut = (s.eyebrow - eyebrowMin).coerceAtLeast(0)
        val supportCut = (s.support - supportMin).coerceAtLeast(0)
        val cut = minOf(over, eyebrowCut + supportCut)
        if (cut > 0) {
            // Shared out by what each line can give, so both keep a similar share of their text
            val fromEyebrow = if (eyebrowCut + supportCut == 0) 0 else (cut * eyebrowCut.toFloat() / (eyebrowCut + supportCut)).roundToInt()
            s = s.copy(eyebrow = s.eyebrow - fromEyebrow, support = s.support - (cut - fromEyebrow))
        }
        return s
    }

    /**
     * Whether the wide Glance's card uses the bold 2-row layout: the hero is at least [minHeroPx]
     * (80 dp) tall and the block fits in it at its smallest ([smallestBlockPx]: every line at its
     * text size, the headline at its minimum, the reserved buttons, the plate's padding and the
     * pips under it).
     */
    @JvmStatic
    fun boldFits(heroPx: Int, minHeroPx: Int, smallestBlockPx: Int): Boolean =
        heroPx > 0 && heroPx >= minHeroPx && heroPx >= smallestBlockPx

    /**
     * Whether the bold block's pictures (a match's crests, art) give way to its text: when any of
     * its lines ([needs]: eyebrow, support and the headline at its smallest size, in px) would be
     * cut with the pictures beside it ([roomWithVisuals] px). Text wins over pictures, so a narrow
     * wide card shows "Man City v Spurs" whole instead of "Man C…" next to two crests (Alex,
     * 2 Jan 2027, video 18486).
     */
    @JvmStatic
    fun visualsGiveWay(roomWithVisuals: Int, needs: List<Float>): Boolean =
        needs.any { it > roomWithVisuals }

    /**
     * Lines for the bold headline (Enhanced Glance PR #69, 2 Jan 2027; DESIGN.md: labels never
     * truncate). A headline on its card's own [wanted] lines stays so when it fits on one line at
     * its smallest size (24 sp, [oneLineFitsAtMin]) or the card already allows more; otherwise it
     * wraps to two lines when the block has [spareHeight] px for the [extraHeight] two lines need
     * over its slot. With no room it stays on one line (cut at the end, the last resort).
     */
    @JvmStatic
    fun headlineLines(wanted: Int, oneLineFitsAtMin: Boolean, extraHeight: Int, spareHeight: Int): Int = when {
        wanted != 1 || oneLineFitsAtMin -> wanted
        extraHeight <= spareHeight -> 2
        else -> 1
    }

    /**
     * One text size for a row of values sharing equal columns (a panel's figures, the hours'
     * labels): [basePx] when the widest value ([widthsAtBase], measured at [basePx]) fits [room]
     * px, else scaled down to fit in [stepPx] steps, never below [minPx] (it is then cut at that
     * size). One size for the whole row, so the values stay in line (video 18486: "Ma… 4:3… Sp…").
     */
    @JvmStatic
    fun sharedTextSize(basePx: Float, minPx: Float, stepPx: Float, widthsAtBase: List<Float>, room: Float): Float {
        val widest = widthsAtBase.maxOrNull() ?: return basePx
        if (widest <= 0f || widest <= room) return basePx
        if (room <= 0f) return minPx
        val raw = basePx * room / widest
        val stepped = if (stepPx > 0f) kotlin.math.floor(raw / stepPx) * stepPx else raw
        return stepped.coerceIn(minPx.coerceAtMost(basePx), basePx)
    }

    /**
     * The one row of a rows panel drawn as a big ticking countdown: the index of the only row with
     * an end time, when exactly one row has one and it is still ahead of [now]. Null otherwise
     * (no timer, several timers, or it has ended): the rows are drawn as rows.
     */
    @JvmStatic
    fun singleCountdown(endsAt: List<Long?>, now: Long): Int? {
        val timed = endsAt.withIndex().filter { it.value != null }
        if (timed.size != 1) return null
        val only = timed.first()
        return only.index.takeIf { (only.value ?: 0L) > now }
    }

    /**
     * Whether an hourly panel keeps its caption: only when caption, gap and the hours fit its
     * height together. Otherwise the caption goes and the hours stay whole (never clipped).
     */
    @JvmStatic
    fun hourlyKeepsCaption(panelHeight: Int, captionHeight: Int, gap: Int, hoursHeight: Int): Boolean =
        panelHeight <= 0 || captionHeight + gap + hoursHeight <= panelHeight

    /**
     * Whether a card is drawn as a now-playing panel on the wide Glance: a player card
     * ([isMedia]) that the app sent no panel for ([hasPanel] false) and that has art or buttons
     * to move there. Its art and buttons then leave the card (never drawn twice).
     */
    @JvmStatic
    fun nowPlayingPanel(isMedia: Boolean, hasPanel: Boolean, artCount: Int, buttonCount: Int): Boolean =
        isMedia && !hasPanel && (artCount > 0 || buttonCount > 0)
}
