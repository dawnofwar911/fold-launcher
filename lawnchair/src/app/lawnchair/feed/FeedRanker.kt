package app.lawnchair.feed

import kotlin.math.exp
import kotlin.math.ln

/**
 * Fold Launcher: orders stories for the feed, all on the device.
 *
 * score = recency × topic weight × source weight × publisher weight, where recency halves every
 * [HALF_LIFE_HOURS] hours. Stories about the same event are grouped ([StoryClusterer]) into one
 * card: its lead is the story with a picture, then the source you prefer, then the newest; the card
 * scores as its best story, a little more when several outlets cover it. Then:
 * - one card per event (a cluster kept apart only by the size cap is folded into the first card),
 * - no single entity ("Cuba") on more than [ENTITY_CAP] cards in the first [SATURATION_WINDOW],
 *   unless it is the feed topic you follow,
 * - no more than two cards in a row share a topic.
 */
object FeedRanker {
    const val HALF_LIFE_HOURS = 14.0
    private const val MAX_AGE_MS = 4L * 24 * 60 * 60_000L
    private const val MAX_ITEMS = 150
    const val SATURATION_WINDOW = 15
    const val ENTITY_CAP = 2

    /** Clustering only depends on the stories, not on weights: kept for the last set of stories. */
    private class Memo(val key: List<String>, val result: StoryClusterer.Result)

    @Volatile private var memo: Memo? = null

    private class Card(
        val members: MutableList<Pair<FeedItem, Double>>,
        val score: Double,
        val entities: Set<String>,
        val index: Int,
    )

    fun rank(
        items: List<FeedItem>,
        weights: Map<String, Double>,
        hidden: Set<String>,
        now: Long = System.currentTimeMillis(),
    ): List<FeedCluster> {
        fun w(key: String) = weights[key] ?: 1.0

        val fresh = items.asSequence()
            .filter { now - it.publishedAt < MAX_AGE_MS }
            .distinctBy { it.id }
            .toList()
        if (fresh.isEmpty()) return emptyList()

        fun score(item: FeedItem): Double {
            val ageHours = ((now - item.publishedAt).coerceAtLeast(0L)) / 3_600_000.0
            val recency = exp(-ln(2.0) * ageHours / HALF_LIFE_HOURS)
            val pictureBonus = if (item.imageUrl != null || item.fromGoogleNews) 1.0 else 0.85
            return recency * pictureBonus *
                w(FeedStore.topicKey(item.topic)) *
                w(FeedStore.sourceKey(item.sourceId)) *
                w(FeedStore.publisherKey(item.publisher))
        }

        val result = clusters(fresh)

        // Lead: a picture (a Google News story usually gets one looked up) > preferred source > newest.
        val leadOrder = compareByDescending<Pair<FeedItem, Double>> { (item, _) -> if (item.imageUrl != null) 2 else if (item.fromGoogleNews) 1 else 0 }
            .thenByDescending { (item, _) -> w(FeedStore.sourceKey(item.sourceId)) * w(FeedStore.publisherKey(item.publisher)) }
            .thenByDescending { (item, _) -> item.publishedAt }

        val cards = ArrayList<Card?>(result.clusters.size)
        result.clusters.forEachIndexed { c, indices ->
            val all = indices.map { fresh[it] }
            val hiddenCount = all.count { it.id in hidden }
            // Hiding a card hides all its stories; a newer story joining that event stays hidden
            // with it. One story hidden on its own just leaves the card.
            if (hiddenCount > 0 && hiddenCount * 2 >= all.size) {
                cards += null
                return@forEachIndexed
            }
            val members = all.filter { it.id !in hidden }.map { it to score(it) }.filter { it.second > 0.0 }
            if (members.isEmpty()) {
                cards += null
                return@forEachIndexed
            }
            val sorted = members.sortedWith(leadOrder).toMutableList()
            val lead = sorted.removeAt(0)
            sorted.sortByDescending { it.second }
            val outlets = members.map { it.first.publisher.lowercase() }.distinct().size
            val coverage = 1.0 + 0.04 * (outlets - 1).coerceIn(0, 5)
            val best = members.maxOf { it.second }
            cards += Card((listOf(lead) + sorted).toMutableList(), best * coverage, cardEntities(indices, lead.first, fresh, result), c)
        }

        val siblings = HashMap<Int, MutableSet<Int>>()
        result.siblings.forEach { (a, b) ->
            siblings.getOrPut(a) { HashSet() } += b
            siblings.getOrPut(b) { HashSet() } += a
        }

        val pool = cards.filterNotNull().sortedByDescending { it.score }.toMutableList()
        return arrange(pool, siblings, cards).take(MAX_ITEMS).map { card ->
            val lead = card.members.first().first
            val seen = HashSet<String>()
            seen += dupKey(lead)
            val others = card.members.drop(1).map { it.first }.filter { seen.add(dupKey(it)) }
            FeedCluster(lead, others)
        }
    }

    /** The same headline from the same outlet through two feeds counts once. */
    private fun dupKey(item: FeedItem) = item.publisher.lowercase() + "|" + StoryClusterer.tokens(item.title).sorted().joinToString(" ")

    private fun clusters(items: List<FeedItem>): StoryClusterer.Result {
        val key = items.map { it.id }
        memo?.let { if (it.key == key) return it.result }
        val result = StoryClusterer.cluster(
            items.map { StoryClusterer.Input(title = it.title, snippet = it.summary, publishedAt = it.publishedAt, topic = it.topic) },
        )
        memo = Memo(key, result)
        return result
    }

    /**
     * What a card is about, for saturation: the lead's entities that most of the card shares,
     * minus the words of the topics its stories came from (a topic you follow is never capped).
     */
    private fun cardEntities(indices: List<Int>, lead: FeedItem, items: List<FeedItem>, result: StoryClusterer.Result): Set<String> {
        val leadIndex = indices.firstOrNull { items[it].id == lead.id } ?: indices.first()
        val leadEntities = result.entities[leadIndex]
        val topicWords = indices.flatMap { i -> items[i].topic.split(' ', ',', '·').filter { it.isNotBlank() }.map(StoryClusterer::norm) }.toSet()
        val need = (indices.size + 1) / 2
        return leadEntities.filterTo(HashSet()) { e ->
            e !in topicWords && (indices.size == 1 || indices.count { e in result.entities[it] } >= need)
        }
    }

    /**
     * Greedy, best first: skip a card whose entity already has [ENTITY_CAP] cards in the first
     * [SATURATION_WINDOW], and a card whose topic the previous two cards share, when another card fits.
     * A card placed takes in the clusters it was kept apart from only by the size cap.
     */
    private fun arrange(pool: MutableList<Card>, siblings: Map<Int, Set<Int>>, byIndex: List<Card?>): List<Card> {
        val out = ArrayList<Card>(pool.size)
        val entityCount = HashMap<String, Int>()
        val folded = HashSet<Int>()
        while (pool.isNotEmpty()) {
            val lastTwo = out.takeLast(2).map { it.members.first().first.topic.lowercase() }
            val blockedTopic = if (lastTwo.size == 2 && lastTwo[0] == lastTwo[1]) lastTwo[0] else null
            val saturating = out.size < SATURATION_WINDOW
            fun topicOk(c: Card) = blockedTopic == null || c.members.first().first.topic.lowercase() != blockedTopic
            fun entityOk(c: Card) = !saturating || c.entities.none { (entityCount[it] ?: 0) >= ENTITY_CAP }
            var index = pool.indexOfFirst { topicOk(it) && entityOk(it) }
            if (index < 0) index = pool.indexOfFirst { entityOk(it) }
            if (index < 0) index = pool.indexOfFirst { topicOk(it) }
            if (index < 0) index = 0
            val card = pool.removeAt(index)
            out += card
            if (saturating) card.entities.forEach { entityCount[it] = (entityCount[it] ?: 0) + 1 }
            // One card per event.
            siblings[card.index]?.forEach { s ->
                if (s in folded) return@forEach
                val sibling = byIndex.getOrNull(s) ?: return@forEach
                if (pool.remove(sibling)) {
                    folded += s
                    card.members += sibling.members.sortedByDescending { it.second }
                }
            }
        }
        return out
    }
}
