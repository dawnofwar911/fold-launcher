package app.lawnchair.feed

import kotlin.math.exp
import kotlin.math.ln

/**
 * Fold Launcher: orders stories for the feed, all on the device.
 *
 * score = recency × topic weight × source weight × publisher weight, where recency halves every
 * [HALF_LIFE_HOURS] hours. Near-identical headlines from different sources are merged (the copy
 * with a picture and the better score wins), and no more than two stories in a row share a topic.
 */
object FeedRanker {
    const val HALF_LIFE_HOURS = 14.0
    private const val MAX_AGE_MS = 4L * 24 * 60 * 60_000L
    private const val MAX_ITEMS = 150
    private const val SIMILAR = 0.6

    fun rank(
        items: List<FeedItem>,
        weights: Map<String, Double>,
        hidden: Set<String>,
        now: Long = System.currentTimeMillis(),
    ): List<FeedItem> {
        fun w(key: String) = weights[key] ?: 1.0

        val scored = items.asSequence()
            .filter { it.id !in hidden }
            .filter { now - it.publishedAt < MAX_AGE_MS }
            .map { item ->
                val ageHours = ((now - item.publishedAt).coerceAtLeast(0L)) / 3_600_000.0
                val recency = exp(-ln(2.0) * ageHours / HALF_LIFE_HOURS)
                val pictureBonus = if (item.imageUrl != null || item.fromGoogleNews) 1.0 else 0.85
                val score = recency * pictureBonus *
                    w(FeedStore.topicKey(item.topic)) *
                    w(FeedStore.sourceKey(item.sourceId)) *
                    w(FeedStore.publisherKey(item.publisher))
                item to score
            }
            .filter { it.second > 0.0 }
            .sortedByDescending { it.second }
            .toList()

        // Dedupe near-identical headlines, best first.
        val kept = ArrayList<Pair<FeedItem, Double>>()
        val keptWords = ArrayList<Set<String>>()
        for (pair in scored) {
            val words = words(pair.first.title)
            val dup = keptWords.indexOfFirst { similarity(it, words) >= SIMILAR }
            if (dup >= 0) {
                val existing = kept[dup].first
                // Prefer the copy with a picture, keeping the better score.
                if (existing.imageUrl == null && pair.first.imageUrl != null) {
                    kept[dup] = pair.first to kept[dup].second
                }
                continue
            }
            kept += pair
            keptWords += words
            if (kept.size >= MAX_ITEMS) break
        }

        return diversify(kept.map { it.first })
    }

    /** Greedy: take the best next story whose topic isn't the same as the previous two. */
    fun diversify(sorted: List<FeedItem>): List<FeedItem> {
        val pool = sorted.toMutableList()
        val out = ArrayList<FeedItem>(pool.size)
        while (pool.isNotEmpty()) {
            val lastTwo = out.takeLast(2).map { it.topic.lowercase() }
            val blocked = lastTwo.size == 2 && lastTwo[0] == lastTwo[1]
            val index = if (blocked) {
                pool.indexOfFirst { it.topic.lowercase() != lastTwo[0] }.takeIf { it >= 0 } ?: 0
            } else {
                0
            }
            out += pool.removeAt(index)
        }
        return out
    }

    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val STOP = setOf("the", "and", "for", "with", "from", "that", "this", "has", "have", "are", "was", "his", "her", "its", "after", "into", "over")

    fun words(title: String): Set<String> =
        title.lowercase().split(NON_WORD).filter { it.length > 2 && it !in STOP }.toSet()

    fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.count { it in b }
        return inter.toDouble() / (a.size + b.size - inter)
    }
}
