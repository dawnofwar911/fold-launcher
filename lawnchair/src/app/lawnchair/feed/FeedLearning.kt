package app.lawnchair.feed

/**
 * Fold Launcher: how each signal moves the on-device weights (see [FeedRanker]). Explicit
 * feedback moves them a lot, implicit signals (opening a story, how long you stayed) a little.
 */
object FeedLearning {
    private const val LONG_READ_MS = 45_000L
    private const val BOUNCE_MS = 6_000L

    fun opened(store: FeedStore, item: FeedItem) = store.nudgeAll(
        listOf(
            FeedStore.topicKey(item.topic) to 1.06,
            FeedStore.publisherKey(item.publisher) to 1.04,
            FeedStore.sourceKey(item.sourceId) to 1.02,
        ),
    )

    /** Called when the launcher comes back after a story was opened. */
    fun dwell(store: FeedStore, item: FeedItem, ms: Long) {
        when {
            ms >= LONG_READ_MS -> store.nudgeAll(listOf(FeedStore.topicKey(item.topic) to 1.05, FeedStore.publisherKey(item.publisher) to 1.03))
            ms in 0 until BOUNCE_MS -> store.nudge(FeedStore.topicKey(item.topic), 0.97)
        }
    }

    fun moreLikeThis(store: FeedStore, item: FeedItem) = store.nudgeAll(
        listOf(FeedStore.topicKey(item.topic) to 1.35, FeedStore.publisherKey(item.publisher) to 1.1),
    )

    /** The heart turned off again: takes back what [moreLikeThis] added. */
    fun undoMoreLikeThis(store: FeedStore, item: FeedItem) = store.nudgeAll(
        listOf(FeedStore.topicKey(item.topic) to 1 / 1.35, FeedStore.publisherKey(item.publisher) to 1 / 1.1),
    )

    fun lessLikeThis(store: FeedStore, item: FeedItem) = store.nudge(FeedStore.topicKey(item.topic), 0.7)

    /**
     * "Not interested in <source>": for a feed you added (or a shipped one) the feed is switched
     * off, visible in Sources; for a Google News story the outlet behind it is muted.
     */
    fun notInterested(store: FeedStore, item: FeedItem) {
        if (item.fromGoogleNews) {
            store.mute(FeedStore.publisherKey(item.publisher))
        } else {
            store.setEnabled(item.sourceId, false)
        }
    }

    /** The name the "Not interested in …" menu item shows. */
    fun sourceLabel(store: FeedStore, item: FeedItem): String =
        if (item.fromGoogleNews) item.publisher else store.sources.value.firstOrNull { it.id == item.sourceId }?.title ?: item.publisher

    fun hide(store: FeedStore, item: FeedItem) = store.hide(item.id)

    // ---- A card (a cluster of stories about one event) ----

    /**
     * "Less like this" on a card: the lead's topic as for one story, and every other topic that
     * at least half the card's stories came from, each once (a big event shouldn't count 10×).
     */
    fun lessLikeThis(store: FeedStore, cluster: FeedCluster) {
        val items = cluster.items
        val leadTopic = cluster.lead.topic.trim().lowercase()
        val others = items.groupingBy { it.topic.trim().lowercase() }.eachCount()
            .filter { (topic, count) -> topic != leadTopic && count * 2 >= items.size }
            .keys
        val keys = (listOf(cluster.lead.topic) + items.map { it.topic }.filter { it.trim().lowercase() in others })
            .map { FeedStore.topicKey(it) }
            .distinct()
        store.nudgeAll(keys.map { it to 0.7 })
    }

    /** "Hide" on a card hides all its stories. */
    fun hide(store: FeedStore, cluster: FeedCluster) = store.hideAll(cluster.items.map { it.id })
}
