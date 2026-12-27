package app.lawnchair.smartspace.glance

import app.lawnchair.smartspace.model.SmartspaceTarget

/**
 * Fold Launcher: picks the single target At a Glance shows, Pixel-style.
 *
 * Hysteresis keeps the current line on screen unless a challenger beats it by [margin],
 * so the line doesn't flicker between two similar-scoring cards.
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
        val winner = if (current != null && best.score < current.score + margin) current else best
        currentId = winner.id
        return listOf(winner)
    }
}
