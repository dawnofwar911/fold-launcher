package app.lawnchair.smartspace.glance

import app.lawnchair.smartspace.model.SmartspaceScores
import app.lawnchair.smartspace.model.SmartspaceTarget

/**
 * Fold Launcher: orders At a Glance Pixel-style. The card that matters most sits in front,
 * and everything else stays one swipe away.
 *
 * Hysteresis keeps the current front card unless a challenger beats it by [margin],
 * so the front doesn't flicker between two similar-scoring cards.
 */
class GlanceRanker(private val margin: Float = 0.75f) {
    private var currentId: String? = null

    fun pick(targets: List<SmartspaceTarget>): List<SmartspaceTarget> {
        val best = targets.maxByOrNull { it.score }
        if (best == null) {
            currentId = null
            return emptyList()
        }
        val current = currentId?.let { id -> targets.firstOrNull { it.id == id } }
        // A timer, low battery or the torch takes over straight away; everything else waits out the margin.
        val urgent = best.featureType == SmartspaceTarget.FeatureType.FEATURE_TIMER ||
            best.score >= SmartspaceScores.SCORE_LOW_BATTERY
        val needed = if (urgent) 0f else margin
        val winner = if (current != null && best.score <= current.score + needed) current else best
        currentId = winner.id
        // BcSmartspaceView sorts by score, so lift the front card just above the rest.
        val front = if (winner.id == best.id) winner else winner.copy(score = best.score + FRONT_LIFT)
        return listOf(front) + targets.filter { it.id != winner.id }.sortedByDescending { it.score }
    }

    private companion object {
        const val FRONT_LIFT = 0.01f
    }
}
