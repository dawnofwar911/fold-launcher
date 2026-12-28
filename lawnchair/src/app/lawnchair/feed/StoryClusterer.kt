package app.lawnchair.feed

import kotlin.math.abs
import kotlin.math.max

/**
 * Fold Launcher: groups stories about the same event, the Google News / Discover way. Pure Kotlin
 * (no Android), so it can be unit tested on the JVM.
 *
 * Each headline is normalised (lowercase, punctuation and an outlet suffix like " - BBC News"
 * stripped, stopwords dropped, simple plural stemming) into significant tokens, and named
 * entities are read from the ORIGINAL title and snippet: runs of capitalised words that are
 * known to be names in this batch (capitalised mid-sentence in some sentence-case headline), plus
 * acronyms ("NHS", "AI"). "Donald Trump" and "Trump" are one entity because they share a token.
 *
 * Two stories are linked when they were published within [WINDOW_MS] of each other and
 * - token Jaccard >= [JACCARD], or
 * - they share >= 2 entities and Jaccard >= [JACCARD_FLOOR_ENTITIES], or
 * - they share a rare entity (in <= [RARE_FRACTION] of the batch) and Jaccard >= [JACCARD_RARE].
 *
 * Tokens and entities that are in >= [COMMON_FRACTION] of the batch (the subject of a whole feed,
 * like "Tottenham" in a Spurs feed), and an entity that is the story's own feed topic, don't count
 * as evidence. Links are applied strongest first (single linkage, union-find); a cluster never
 * grows past [MAX_CLUSTER], so a chain of loosely related stories can't swallow the feed. A link
 * refused by that cap is reported in [Result.siblings]: the two clusters are the same event.
 */
object StoryClusterer {
    const val WINDOW_MS = 48L * 60 * 60_000L
    const val JACCARD = 0.3
    const val JACCARD_RARE = 0.2
    const val JACCARD_FLOOR_ENTITIES = 0.15
    const val RARE_FRACTION = 0.03
    const val COMMON_FRACTION = 0.10
    const val MAX_CLUSTER = 12

    data class Input(
        val title: String,
        val snippet: String? = null,
        val publishedAt: Long,
        /** The feed topic the story came from ("Tottenham Hotspur"); its words aren't evidence. */
        val topic: String = "",
    )

    data class Result(
        /** Clusters as indices into the input, each in input order; every input is in exactly one. */
        val clusters: List<List<Int>>,
        /** Per input: the entity tokens it mentions (generic words like "UK" left out). */
        val entities: List<Set<String>>,
        /** Pairs of cluster indices (into [clusters]) about the same event, kept apart only by the size cap. */
        val siblings: Set<Pair<Int, Int>>,
    )

    private val STOP = setOf(
        "a", "an", "the", "and", "or", "but", "if", "of", "to", "in", "on", "at", "by", "for", "with", "from",
        "into", "onto", "over", "under", "about", "after", "before", "as", "is", "are", "was", "were", "be",
        "been", "being", "has", "have", "had", "do", "does", "did", "will", "would", "can", "could", "should",
        "may", "might", "must", "shall", "this", "that", "these", "those", "it", "its", "he", "she", "they",
        "them", "his", "her", "their", "our", "we", "you", "your", "i", "me", "my", "us", "not", "no", "yes",
        "than", "then", "so", "up", "out", "off", "down", "new", "says", "say", "said", "amid", "more", "most",
        "just", "also", "who", "what", "when", "where", "why", "how", "which", "while", "during", "against",
        "between", "via", "per", "vs", "v", "live", "latest", "update", "updates", "report", "reports", "video",
        "watch", "news", "year", "years", "day", "days", "week", "weeks", "time", "first", "last", "one", "two",
        "three", "get", "gets", "got", "make", "makes", "made", "take", "takes", "back", "here", "there", "now",
        "still", "set", "sets", "very", "all", "any", "some", "many", "much", "other",
    )
    private val CALENDAR = setOf(
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "january", "february",
        "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
    )

    /** Capitalised but not a subject on its own; never an entity. */
    private val GENERIC = setOf(
        "uk", "us", "usa", "britain", "british", "england", "english", "america", "american", "world", "bbc",
        "news", "live", "christmas", "xmas", "eve", "boxing", "day", "new", "year", "premier", "league", "cup",
        "championship", "grand", "prix",
    ).mapTo(HashSet()) { norm(it) }

    /** Words that start a headline capitalised (or are shouty labels) and aren't names. */
    private val ENTITY_STOP = setOf(
        "man", "woman", "men", "women", "boy", "girl", "teen", "teenager", "child", "children", "mum", "dad",
        "police", "mp", "pm", "minister", "boss", "star", "fan", "fans", "player", "players", "report", "watch",
        "quiz", "video", "live", "xi", "tv", "vs", "fc", "part",
    ).mapTo(HashSet()) { norm(it) }

    private val OUTLET_SUFFIX = Regex("\\s+[-|\u2013\u2014]\\s+[^-|\u2013\u2014]{2,60}$")
    private val WORD = Regex("[\\p{L}\\p{N}'\u2019]+")
    private val SENTENCE_BREAK = Regex("[.!?:;\"\u201C\u201D\u2018]+\\s*|\\s[-\u2013\u2014]\\s")

    fun stripOutlet(title: String): String = OUTLET_SUFFIX.replace(title, "").trim()

    private fun words(text: String): List<String> = WORD.findAll(text).map { it.value.replace('\u2019', '\'') }.toList()

    private fun stem(w: String): String = when {
        w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
        w.length > 4 && (w.endsWith("ches") || w.endsWith("shes") || w.endsWith("sses") || w.endsWith("xes")) -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") && !(w.endsWith("ss") || w.endsWith("us") || w.endsWith("is") || w.endsWith("as") || w.endsWith("os")) -> w.dropLast(1)
        else -> w
    }

    /** Lowercase, possessive and apostrophes dropped, plural stemmed. */
    fun norm(word: String): String = stem(word.lowercase().removeSuffix("'s").replace("'", ""))

    private fun isAcronym(w: String, shouting: Boolean) =
        !shouting && w.length in 2..5 && w.all { it.isLetter() && it.isUpperCase() }

    private fun isShouting(text: String) = text.any { it.isLetter() } && text.uppercase() == text

    /** The significant tokens of a headline, for Jaccard. */
    fun tokens(title: String): Set<String> {
        val t = stripOutlet(title)
        val shouting = isShouting(t)
        val out = HashSet<String>()
        for (w in words(t)) {
            if (isAcronym(w, shouting)) {
                out += w.lowercase()
                continue
            }
            val n = norm(w)
            if (n.length < 2 || n in STOP || n in CALENDAR) continue
            out += n
        }
        return out
    }

    private fun sentences(text: String): List<List<String>> =
        text.split(SENTENCE_BREAK).map { words(it) }.filter { it.isNotEmpty() }

    /** Most words capitalised: a Title Case headline, where capitals say nothing about names. */
    private fun titleCase(ws: List<String>): Boolean {
        val alpha = ws.filter { it[0].isLetter() && it.lowercase() !in STOP }
        if (alpha.size < 3) return false
        return alpha.count { it[0].isUpperCase() }.toDouble() / alpha.size > 0.6
    }

    /** Words capitalised mid-sentence in a sentence-case headline or snippet somewhere in the batch. */
    private fun knownNames(texts: List<String>): Set<String> {
        val known = HashSet<String>()
        for (text in texts) {
            for (ws in sentences(text)) {
                if (titleCase(ws)) continue
                for (w in ws.drop(1)) {
                    if (w[0].isUpperCase() && !w.all { it.isUpperCase() }) {
                        val n = norm(w)
                        if (n.length > 2 && n !in STOP && n !in CALENDAR && n !in ENTITY_STOP) known += n
                    }
                }
            }
        }
        return known
    }

    /** Entity phrases: runs of adjacent capitalised names, each the set of its tokens. */
    private fun entities(text: String, known: Set<String>): List<Set<String>> {
        val out = LinkedHashSet<Set<String>>()
        for (ws in sentences(text)) {
            val shouting = isShouting(ws.joinToString(" "))
            val run = ArrayList<String>()
            fun flush() {
                val phrase = run.filterTo(HashSet()) { it !in GENERIC }
                if (phrase.isNotEmpty()) out += phrase
                run.clear()
            }
            for (w in ws) {
                val lower = w.lowercase()
                when {
                    isAcronym(w, shouting) && lower !in ENTITY_STOP -> run += lower
                    w[0].isUpperCase() && norm(w) in known -> run += norm(w)
                    else -> flush()
                }
            }
            flush()
        }
        return out.toList()
    }

    /** Phrases of [a] that share a token (not in [ignore]) with a different phrase of [b]. */
    private fun shared(a: List<Set<String>>, b: List<Set<String>>, ignore: Set<String>): List<Set<String>> {
        val out = ArrayList<Set<String>>()
        val used = BooleanArray(b.size)
        for (p in a) {
            val useful = p - ignore
            if (useful.isEmpty()) continue
            for (k in b.indices) {
                if (used[k]) continue
                val common = useful intersect b[k]
                if (common.isNotEmpty()) {
                    used[k] = true
                    out += common
                    break
                }
            }
        }
        return out
    }

    private class Link(val strength: Double, val i: Int, val j: Int)

    fun cluster(inputs: List<Input>, maxCluster: Int = MAX_CLUSTER): Result {
        val n = inputs.size
        if (n == 0) return Result(emptyList(), emptyList(), emptySet())

        val titles = inputs.map { stripOutlet(it.title) }
        val known = knownNames(titles + inputs.mapNotNull { it.snippet })
        val ents = inputs.mapIndexed { i, inp -> entities(titles[i] + ". " + (inp.snippet ?: ""), known) }
        val rawTokens = inputs.map { tokens(it.title) }

        val commonCut = max(5.0, COMMON_FRACTION * n)
        val rareCut = max(2.0, RARE_FRACTION * n)
        val tokenDf = HashMap<String, Int>()
        rawTokens.forEach { t -> t.forEach { tokenDf[it] = (tokenDf[it] ?: 0) + 1 } }
        val toks = rawTokens.map { t -> t.filterTo(HashSet()) { (tokenDf[it] ?: 0) < commonCut } }
        val entityDf = HashMap<String, Int>()
        ents.forEach { e -> e.flatten().toSet().forEach { entityDf[it] = (entityDf[it] ?: 0) + 1 } }
        val commonEntities = entityDf.filterValues { it >= commonCut }.keys
        val topics = inputs.map { inp -> words(inp.topic).mapTo(HashSet()) { norm(it) } }

        // Compare only stories within the time window of each other.
        val order = inputs.indices.sortedBy { inputs[it].publishedAt }
        val links = ArrayList<Link>()
        for (x in order.indices) {
            val i = order[x]
            for (y in x + 1 until order.size) {
                val j = order[y]
                if (abs(inputs[j].publishedAt - inputs[i].publishedAt) > WINDOW_MS) break
                val a = toks[i]
                val b = toks[j]
                if (a.isEmpty() || b.isEmpty()) continue
                val inter = a.count { it in b }
                val jaccard = inter.toDouble() / (a.size + b.size - inter)
                val sharedEntities = if (ents[i].isEmpty() || ents[j].isEmpty()) {
                    emptyList()
                } else {
                    shared(ents[i], ents[j], commonEntities + topics[i] + topics[j])
                }
                val rare = sharedEntities.any { p -> p.any { (entityDf[it] ?: 0) <= rareCut } }
                val linked = jaccard >= JACCARD ||
                    (sharedEntities.size >= 2 && jaccard >= JACCARD_FLOOR_ENTITIES) ||
                    (sharedEntities.isNotEmpty() && rare && jaccard >= JACCARD_RARE)
                if (linked) links += Link(jaccard + 0.1 * sharedEntities.size, i, j)
            }
        }

        // Single linkage, strongest links first, capped.
        val parent = IntArray(n) { it }
        val size = IntArray(n) { 1 }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) {
                parent[r] = parent[parent[r]]
                r = parent[r]
            }
            return r
        }
        val refused = ArrayList<Pair<Int, Int>>()
        links.sortByDescending { it.strength }
        for (link in links) {
            var ri = find(link.i)
            var rj = find(link.j)
            if (ri == rj) continue
            if (size[ri] + size[rj] > maxCluster) {
                refused += link.i to link.j
                continue
            }
            if (size[ri] < size[rj]) ri = rj.also { rj = ri }
            parent[rj] = ri
            size[ri] += size[rj]
        }

        val byRoot = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) byRoot.getOrPut(find(i)) { ArrayList() } += i
        val clusters = byRoot.values.map { it.toList() }
        val clusterOf = IntArray(n)
        clusters.forEachIndexed { c, members -> members.forEach { clusterOf[it] = c } }
        val siblings = refused.mapNotNullTo(HashSet()) { (i, j) ->
            val a = clusterOf[i]
            val b = clusterOf[j]
            if (a == b) null else minOf(a, b) to maxOf(a, b)
        }
        return Result(clusters, ents.map { e -> e.flatten().toSet() }, siblings)
    }
}
