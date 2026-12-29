package app.lawnchair.parity

import app.lawnchair.feed.FeedItem
import app.lawnchair.feed.FeedRanker
import app.lawnchair.smartspace.glance.GlanceNotices
import app.lawnchair.smartspace.glance.NowPlayingMatch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Origami: runs the shared golden fixtures (fold/parity/fixtures, see docs/PARITY.md) through
 * Origami's own code. Each case's input goes to the function under test and the answer is turned
 * back into the plain JSON its "expect" holds, so Enhanced Glance and Enhanced Feed can copy the
 * fixture files byte for byte and check their copies the same way.
 */
object ParityFixtures {

    fun load(name: String): JsonObject {
        val stream = ParityFixtures::class.java.classLoader?.getResourceAsStream(name)
            ?: error("Fixture $name is not on the test classpath (fold/parity/fixtures)")
        return Json.parseToJsonElement(stream.bufferedReader(Charsets.UTF_8).use { it.readText() }).jsonObject
    }

    // ---- glance_notices.json ----

    fun walletAppName(case: JsonObject): JsonElement =
        GlanceNotices.walletAppName(case.str("packageName")!!).json()

    fun classifyWallet(case: JsonObject): JsonElement {
        val n = case.obj("notice")
        val decision = GlanceNotices.classifyWallet(
            GlanceNotices.WalletNotice(
                packageName = n.str("packageName")!!,
                title = n.str("title").orEmpty(),
                text = n.str("text").orEmpty(),
                category = n.str("category"),
                channelId = n.str("channelId"),
                channelName = n.str("channelName"),
                ongoing = n.bool("ongoing"),
            ),
        )
        return JsonObject(mapOf("kind" to decision.kind?.name.json(), "reason" to decision.reason.json()))
    }

    fun flightCodeIn(case: JsonObject): JsonElement = GlanceNotices.flightCodeIn(case.str("text")!!).json()

    fun parcelState(case: JsonObject): JsonElement = GlanceNotices.parcelState(case.str("text")!!)?.name.json()

    // ---- now_playing_match.json ----

    fun sameTrack(case: JsonObject): JsonElement = JsonPrimitive(
        NowPlayingMatch.sameTrack(case.str("phoneTitle"), case.str("phoneArtist"), case.str("title"), case.str("artist")),
    )

    fun why(case: JsonObject): JsonElement {
        val s = case.obj("session")
        val h = case.obj("house")
        val session = NowPlayingMatch.Session(
            title = s.str("title"),
            artist = s.str("artist"),
            packageName = s.str("packageName"),
            apps = s.strings("apps"),
            remote = s.bool("remote"),
            extras = s.strings("extras"),
        )
        return NowPlayingMatch.why(
            session,
            title = h.str("title"),
            artist = h.str("artist"),
            app = h.str("app"),
            device = h.str("device").orEmpty(),
            playing = h.bool("playing"),
            playingCount = case["playingCount"]!!.jsonPrimitive.longOrNull!!.toInt(),
        ).json()
    }

    // ---- feed_ranker.json ----

    fun rank(case: JsonObject): JsonElement {
        val items = case["items"]!!.jsonArray.map { e ->
            val o = e.jsonObject
            FeedItem(
                id = o.str("id")!!,
                sourceId = o.str("sourceId")!!,
                topic = o.str("topic").orEmpty(),
                title = o.str("title").orEmpty(),
                link = o.str("link").orEmpty(),
                publisher = o.str("publisher").orEmpty(),
                publisherSite = o.str("publisherSite"),
                publishedAt = o["publishedAt"]!!.jsonPrimitive.longOrNull!!,
                imageUrl = o.str("imageUrl"),
                fromGoogleNews = o.bool("fromGoogleNews"),
                summary = o.str("summary"),
            )
        }
        val weights = case.obj("weights").mapValues { it.value.jsonPrimitive.doubleOrNull!! }
        val hidden = case.strings("hidden").toSet()
        val now = case["now"]!!.jsonPrimitive.longOrNull!!
        val cards = FeedRanker.rank(items, weights, hidden, now)
        return JsonArray(cards.map { c -> JsonArray((listOf(c.lead) + c.others).map { JsonPrimitive(it.id) }) })
    }

    // ---- helpers ----

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.obj(key: String): JsonObject = this[key]?.jsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()
    private fun String?.json(): JsonElement = if (this == null) JsonNull else JsonPrimitive(this)
}
