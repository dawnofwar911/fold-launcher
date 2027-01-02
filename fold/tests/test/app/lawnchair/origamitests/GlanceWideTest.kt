package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.wide.GlanceWideModel
import app.lawnchair.smartspace.glance.wide.GlanceWideModel.Detail
import app.lawnchair.smartspace.glance.wide.GlanceWideModel.Kind
import dev.dawnofwar911.core.protocol.GlanceWide
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * glance-wide v1 (docs/contracts/glance-wide-v1.md): Origami's side of the contract, driven by the
 * shared JSON fixtures in origami-core (core/fixtures/glance-wide-v1/, the same files Enhanced
 * Glance tests its payload against). Each fixture's cases say what Origami must draw: the layout
 * kind, the tiles for a front card, and what each card's detail panel keeps after capping.
 */
class GlanceWideTest {

    private fun fixtureDir(): File {
        val candidates = listOf("core/fixtures/glance-wide-v1", "../core/fixtures/glance-wide-v1", "../../core/fixtures/glance-wide-v1")
        return candidates.map(::File).firstOrNull { it.isDirectory }
            ?: error("glance-wide fixtures not found (core submodule at v0.3.0+?) from ${File(".").absolutePath}")
    }

    private fun load(name: String): Map<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        return tree(Json.parseToJsonElement(File(fixtureDir(), name).readText())) as Map<String, Any?>
    }

    /** JSON to the same tree GlanceWideBundles makes from a Bundle (numbers: Long or Double). */
    private fun tree(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonObject -> e.mapValues { tree(it.value) }
        is JsonArray -> e.map { tree(it) }
        is JsonPrimitive -> when {
            e.isString -> e.content
            e.booleanOrNull != null -> e.booleanOrNull
            e.content.contains('.') || e.content.contains('e') || e.content.contains('E') -> e.content.toDouble()
            else -> e.content.toLong()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.m(): Map<String, Any?> = this as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun Any?.l(): List<Any?> = this as List<Any?>

    private fun runFixture(name: String) {
        val fx = load(name)
        val feedTree = fx["feed"].m()
        val surfaces = fx["space"].m()[GlanceWide.KEY_SURFACES].l().map { GlanceWideModel.parseSpace(it)!! }
        val feed = feedTree[GlanceWide.KEY_WIDE]?.let { GlanceWideModel.parseFeed(it) }
        val targets = feedTree["targets"].l().map { it.m() }
        val ids = targets.map { it["id"] as String }
        val cards = targets.map { GlanceWideModel.parseCard(it[GlanceWide.KEY_WIDE]) }

        for (case in fx["cases"].l().map { it.m() }) {
            val label = "$name / ${case["name"]}"
            val space = case["space"]?.let { GlanceWideModel.parseSpace(it) }
                ?: (case["activeSurface"] as String?)?.let { s -> surfaces.first { it.surface == s } }
                ?: surfaces.first { it.active }
            val d = GlanceWideModel.decide(
                settingOn = case["settingOn"] as Boolean,
                providerVersion = (case["providerVersion"] as Number).toInt(),
                feed = feed,
                space = space,
            )
            val expect = case["expect"].m()
            assertEquals("$label: kind (${d.reason})", expect["kind"], d.kind.name.lowercase())
            if (d.kind == Kind.NONE) continue
            (expect["tileCount"] as Number?)?.let { assertEquals("$label: tileCount", it.toInt(), d.tileCount) }
            (expect["heroShare"] as Number?)?.let { assertEquals("$label: heroShare", it.toFloat(), d.heroShare, 0.001f) }
            (expect["sizeMismatch"] as Boolean?)?.let { assertEquals("$label: sizeMismatch", it, d.sizeMismatch) }

            expect["tiles"]?.m()?.forEach { (front, want) ->
                val f = ids.indexOf(front)
                assertTrue("$label: front $front exists", f >= 0)
                val got = GlanceWideModel.tiles(
                    ids = ids,
                    pinned = cards.map { it?.pinned ?: false },
                    override = cards[f]?.tileIds.orEmpty(),
                    front = f,
                    count = d.tileCount,
                    mode = d.tileMode,
                ).map { ids[it] }
                assertEquals("$label: tiles for $front", want.l(), got)
            }

            expect["panels"]?.m()?.forEach { (id, wantAny) ->
                val want = wantAny.m()
                val detail = GlanceWideModel.capped(cards[ids.indexOf(id)]?.detail, d.room)
                checkPanel("$label: panel $id", want, detail)
            }
        }
        println("tests: glance-wide fixture $name")
    }

    private fun checkPanel(label: String, want: Map<String, Any?>, detail: Detail?) {
        val type = when (detail) {
            null -> "none"
            is Detail.Rows -> "rows"
            is Detail.Stats -> "stats"
            is Detail.Hourly -> "hourly"
            is Detail.Steps -> "steps"
            is Detail.Note -> "note"
            is Detail.Chart -> "chart"
            is Detail.NowPlaying -> "now_playing"
        }
        assertEquals("$label: type", want["type"], type)
        val count = when (detail) {
            is Detail.Rows -> detail.rows.size
            is Detail.Stats -> detail.stats.size
            is Detail.Hourly -> detail.hours.size
            is Detail.Steps -> detail.steps.size
            is Detail.Chart -> detail.chart.values.size
            else -> null
        }
        (want["count"] as Number?)?.let { assertEquals("$label: count", it.toInt(), count) }
        (want["chips"] as Number?)?.let {
            val chips = when (detail) {
                is Detail.Stats -> detail.chips.size
                is Detail.Note -> detail.chips.size
                else -> -1
            }
            assertEquals("$label: chips", it.toInt(), chips)
        }
        (want["stats"] as Number?)?.let {
            val stats = when (detail) {
                is Detail.Chart -> detail.stats.size
                is Detail.Stats -> detail.stats.size
                else -> -1
            }
            assertEquals("$label: stats", it.toInt(), stats)
        }
        (want["labels"] as Number?)?.let { assertEquals("$label: labels", it.toInt(), (detail as Detail.Chart).chart.labels.size) }
        if (want.containsKey("highlight")) {
            val h = (detail as Detail.Chart).chart.highlight
            val w = want["highlight"]?.l()?.map { (it as Number).toInt() }
            assertEquals("$label: highlight", w, h?.let { listOf(it.first, it.last) })
        }
        if (want.containsKey("marker")) {
            assertEquals("$label: marker", (want["marker"] as Number?)?.toInt(), (detail as Detail.Chart).chart.marker)
        }
        (want["firstTitleLength"] as Number?)?.let {
            val first = (detail as Detail.Rows).rows.first().title
            assertEquals("$label: clipped title length", it.toInt(), first.length)
            assertTrue("$label: ellipsis", first.endsWith("\u2026"))
        }
        (want["boxed"] as Boolean?)?.let { assertEquals("$label: boxed", it, (detail as Detail.Stats).boxed) }
    }

    @Test fun tilesNext() = runFixture("01-tiles-next.json")

    @Test fun dashboard() = runFixture("02-dashboard.json")

    @Test fun tilesPinned() = runFixture("03-tiles-pinned.json")

    @Test fun cardFull() = runFixture("04-card-full.json")

    @Test fun noWide() = runFixture("05-no-wide.json")

    @Test fun mismatchAndNarrow() = runFixture("06-mismatch-narrow.json")

    @Test fun limits() = runFixture("07-limits.json")

    @Test fun hostSpaceMatchesFixture() {
        val fx = load("host-space.json")["space"].m()
        val surfaces = fx[GlanceWide.KEY_SURFACES].l().map { GlanceWideModel.parseSpace(it)!! }
        val built = GlanceWideModel.spaceTree(
            host = fx[GlanceWide.KEY_HOST] as String,
            hosting = fx[GlanceWide.KEY_HOSTING] as Boolean,
            wideAllowed = fx[GlanceWide.KEY_WIDE_ALLOWED] as Boolean,
            generation = (fx[GlanceWide.KEY_SPACE_GENERATION] as Number).toLong(),
            surfaces = surfaces,
        )
        assertEquals(fx.keys, built.keys)
        assertEquals(GlanceWide.VERSION, built[GlanceWide.KEY_VERSION])
        val builtSurfaces = built[GlanceWide.KEY_SURFACES].l().map { it.m() }
        val fxSurfaces = fx[GlanceWide.KEY_SURFACES].l().map { it.m() }
        assertEquals(fxSurfaces.size, builtSurfaces.size)
        for ((a, b) in fxSurfaces.zip(builtSurfaces)) {
            assertEquals(a.keys, b.keys)
            for (k in a.keys) {
                val x = a[k]
                val y = b[k]
                if (x is Number && y is Number) assertEquals(k, x.toDouble(), y.toDouble(), 0.001) else assertEquals(k, x, y)
            }
        }
        println("tests: glance-wide host space keys")
    }

    @Test fun sameSpaceIgnoresSubDpJitter() {
        val a = GlanceWideModel.parseSpace(load("host-space.json")["space"].m()[GlanceWide.KEY_SURFACES].l().first())!!
        assertTrue(a.sameAs(a.copy(widthDp = a.widthDp + 0.3f)))
        assertFalse(a.sameAs(a.copy(widthDp = a.widthDp + 4f)))
        assertFalse(a.sameAs(a.copy(rows = a.rows + 1)))
        assertFalse(a.sameAs(a.copy(active = !a.active)))
    }

    @Test fun geometryKeepsInsideTheGlance() {
        val w = 2000
        val h = 600
        val gap = 24
        for (kind in listOf(Kind.CARD, Kind.TILES, Kind.DASHBOARD)) {
            for (tiles in 0..4) {
                for (detail in listOf(true, false)) {
                    val g = GlanceWideModel.geometry(kind, w, h, gap, if (kind == Kind.DASHBOARD) 0.625f else 0.6f, if (kind == Kind.CARD) 0 else tiles, detail)
                    val boxes = listOfNotNull(g.card, g.detail) + g.tiles
                    for (b in boxes) {
                        assertTrue("$kind $tiles: inside", b.left >= 0 && b.top >= 0 && b.right <= w && b.bottom <= h)
                        assertTrue("$kind $tiles: not empty", b.width > 0 && b.height > 0)
                    }
                    // Nothing overlaps
                    for (i in boxes.indices) for (j in i + 1 until boxes.size) {
                        val a = boxes[i]
                        val b = boxes[j]
                        val overlap = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom
                        assertFalse("$kind $tiles $detail: $a overlaps $b", overlap)
                    }
                    assertEquals(if (kind == Kind.CARD) 0 else tiles, g.tiles.size)
                    if (detail) assertNotNull(g.detail) else assertNull(g.detail)
                }
            }
        }
        println("tests: glance-wide geometry")
    }

    @Test fun barShareAndTones() {
        val chart = GlanceWideModel.ChartData(GlanceWideModel.ChartKind.LEVEL_BARS, listOf(-2f, 5f, 20f, 35f), low = 10f, high = 30f)
        assertEquals(GlanceWideModel.Tone.BELOW_ZERO, GlanceWideModel.barTone(chart, -2f))
        assertEquals(GlanceWideModel.Tone.GOOD, GlanceWideModel.barTone(chart, 5f))
        assertEquals(GlanceWideModel.Tone.MID, GlanceWideModel.barTone(chart, 20f))
        assertEquals(GlanceWideModel.Tone.BAD, GlanceWideModel.barTone(chart, 35f))
        assertTrue(GlanceWideModel.barShare(0f, chart) > 0f)
        assertTrue(GlanceWideModel.barShare(35f, chart) <= 1f)
        assertTrue(GlanceWideModel.barShare(35f, chart) > GlanceWideModel.barShare(20f, chart))
    }
}
