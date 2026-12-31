package app.lawnchair.origamitests

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The sample home databases in fold/tests/fixtures/layouts (separate-layouts plan, M0): anonymised
 * `favorites` rows shaped like Alex's layout, made by fold/tools/generate_layout_fixtures.py.
 */
object LayoutFixtures {

    const val DESKTOP = -100
    const val HOTSEAT = -101
    const val APP = 0
    const val FOLDER = 2
    const val APPWIDGET = 4
    const val CUSTOM_APPWIDGET = 5
    const val WIDGET_STACK = 100

    val NAMES = listOf(
        "alex-cover-5x7",
        "alex-cover-5x7-fine-x24",
        "alex-cover-5x7-widget-stack",
        "alex-cover-5x7-free-glance",
    )

    data class Row(
        val id: Int,
        val title: String?,
        val intent: String?,
        val container: Int,
        val screen: Int,
        val cellX: Int,
        val cellY: Int,
        val spanX: Int,
        val spanY: Int,
        val itemType: Int,
        val appWidgetId: Int,
        val appWidgetProvider: String?,
        val profileId: Int,
        val rank: Int,
    )

    data class Fixture(
        val name: String,
        val cols: Int,
        val rows: Int,
        val hotseat: Int,
        val multiplier: Int,
        val glancePlacement: String,
        val glanceRows: Int,
        val allowedOverlaps: Set<Set<Int>>,
        val items: List<Row>,
    )

    fun dir(): File {
        val candidates = listOf("fold/tests/fixtures/layouts", "../fold/tests/fixtures/layouts", "../../fold/tests/fixtures/layouts")
        return candidates.map(::File).firstOrNull { it.isDirectory }
            ?: error("layout fixtures not found from ${File(".").absolutePath}")
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.num(k: String): Int = (this[k] as? JsonPrimitive)?.intOrNull ?: 0

    fun load(name: String): Fixture {
        val o = Json.parseToJsonElement(File(dir(), "$name.json").readText()).jsonObject
        val grid = o.getValue("grid").jsonObject
        val glance = o.getValue("glance").jsonObject
        val rows = o.getValue("rows").jsonArray.map { e ->
            val r = e.jsonObject
            Row(
                id = r.num("_id"), title = r.str("title"), intent = r.str("intent"),
                container = r.num("container"), screen = r.num("screen"),
                cellX = r.num("cellX"), cellY = r.num("cellY"), spanX = r.num("spanX"), spanY = r.num("spanY"),
                itemType = r.num("itemType"), appWidgetId = r.num("appWidgetId"),
                appWidgetProvider = r.str("appWidgetProvider"), profileId = r.num("profileId"), rank = r.num("rank"),
            )
        }
        val overlaps = (o["allowedOverlaps"] as? JsonArray).orEmpty().map { p ->
            p.jsonArray.map { it.jsonPrimitive.int }.toSet()
        }.toSet()
        return Fixture(
            name = name,
            cols = grid.num("cols"), rows = grid.num("rows"), hotseat = grid.num("hotseat"),
            multiplier = o.num("multiplier").coerceAtLeast(1),
            glancePlacement = glance.str("placement") ?: "", glanceRows = glance.num("rows"),
            allowedOverlaps = overlaps, items = rows,
        )
    }

    fun all(): List<Fixture> = NAMES.map(::load)
}
