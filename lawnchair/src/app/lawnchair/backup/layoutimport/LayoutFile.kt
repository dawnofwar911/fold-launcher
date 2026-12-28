package app.lawnchair.backup.layoutimport

import org.json.JSONArray
import org.json.JSONObject

/**
 * Fold Launcher: a home screen layout written by hand (or transcribed from screenshots of another
 * launcher, whose own database other apps can't read), for [LayoutImporter].
 *
 * ```
 * {"display":"cover", "grid":{"cols":5,"rows":7},
 *  "hotseat":[{"label":"WhatsApp","pkgHint":"com.whatsapp"}],
 *  "pages":[{"items":[
 *    {"type":"app","x":0,"y":2,"w":1,"h":1,"label":"Phone","pkgHint":"com.samsung.android.dialer"},
 *    {"type":"folder","x":3,"y":4,"label":"Social","apps":[{"label":"IMDb"}]},
 *    {"type":"widget","x":2,"y":5,"w":3,"h":1,"widgetProviderHint":"com.sec.android.daemonapp","widgetKind":"weather"},
 *    {"type":"glance","x":0,"y":0,"w":5,"h":2}]}]}
 * ```
 *
 * Apps are matched by package first and then by label, so a label is enough. `"profile":"work"`
 * prefers the work profile's copy of an app. A label shown cut short can be given as `"shown"`
 * ("Voice Record..."), which is matched as a prefix. "glance" items stand for the other launcher's
 * top widget and are not imported (Fold's own Glance keeps its place).
 */
data class LayoutFile(
    val columns: Int?,
    val rows: Int?,
    val display: Display?,
    val hotseat: List<LayoutApp>,
    val pages: List<List<LayoutItem>>,
) {
    enum class Display { COVER, INNER }

    val appCount get() = hotseat.size + pages.sumOf { page -> page.sumOf { it.appCount } }
    val folderCount get() = pages.sumOf { page -> page.count { it.type == LayoutItem.Type.FOLDER } }
    val widgetCount get() = pages.sumOf { page -> page.count { it.type == LayoutItem.Type.WIDGET } }

    companion object {
        fun parse(text: String): LayoutFile {
            val root = JSONObject(text)
            val grid = root.optJSONObject("grid")
            val pagesJson = root.optJSONArray("pages") ?: JSONArray()
            var nextId = 0
            val pages = (0 until pagesJson.length()).map { index ->
                val page = pagesJson.get(index)
                // A page is {"items":[...]} or just the array of items.
                val items = when (page) {
                    is JSONObject -> page.optJSONArray("items") ?: JSONArray()
                    is JSONArray -> page
                    else -> JSONArray()
                }
                (0 until items.length()).mapNotNull { items.optJSONObject(it)?.let(LayoutItem::parse) }
                    // A stable id per item, in file order, so a widget's chosen match survives re-planning.
                    .map { it.copy(id = nextId++) }
            }
            val hotseatJson = root.optJSONArray("hotseat") ?: JSONArray()
            val hotseat = (0 until hotseatJson.length()).mapNotNull { LayoutApp.parse(hotseatJson.opt(it)) }
            require(pages.any { it.isNotEmpty() } || hotseat.isNotEmpty()) { "The layout file has no items" }
            return LayoutFile(
                columns = grid?.optPositiveInt("cols"),
                rows = grid?.optPositiveInt("rows"),
                display = when (root.optString("display").lowercase()) {
                    "cover", "outer", "front" -> Display.COVER
                    "inner", "main", "unfolded" -> Display.INNER
                    else -> null
                },
                hotseat = hotseat,
                pages = pages,
            )
        }
    }
}

data class LayoutApp(
    val label: String,
    val pkgHint: String?,
    val shown: String?,
    val work: Boolean,
) {
    companion object {
        fun parse(value: Any?): LayoutApp? = when (value) {
            is String -> value.takeIf { it.isNotBlank() }?.let { LayoutApp(it, null, null, false) }
            is JSONObject -> {
                val label = value.optStringOrNull("label")
                val pkg = value.optStringOrNull("pkgHint") ?: value.optStringOrNull("package")
                if (label == null && pkg == null) {
                    null
                } else {
                    LayoutApp(
                        label = label ?: pkg!!,
                        pkgHint = pkg,
                        shown = value.optStringOrNull("shown"),
                        work = value.optString("profile").equals("work", ignoreCase = true),
                    )
                }
            }
            else -> null
        }
    }
}

data class LayoutItem(
    val type: Type,
    val x: Int,
    val y: Int,
    val spanX: Int,
    val spanY: Int,
    val label: String?,
    val app: LayoutApp?,
    val apps: List<LayoutApp>,
    val widgetProviderHint: String?,
    val widgetAppLabel: String?,
    val widgetKind: String?,
    /** Position in the file (see [LayoutFile.parse]), -1 until assigned. */
    val id: Int = -1,
) {
    enum class Type { APP, FOLDER, WIDGET, GLANCE }

    val appCount get() = when (type) {
        Type.APP -> 1
        Type.FOLDER -> apps.size
        else -> 0
    }

    companion object {
        fun parse(json: JSONObject): LayoutItem? {
            val type = when (json.optString("type").lowercase()) {
                "app", "shortcut" -> Type.APP
                "folder" -> Type.FOLDER
                "widget" -> Type.WIDGET
                "glance", "smartspace", "ataglance" -> Type.GLANCE
                else -> return null
            }
            val appsJson = json.optJSONArray("apps") ?: JSONArray()
            return LayoutItem(
                type = type,
                x = json.optInt("x", 0).coerceAtLeast(0),
                y = json.optInt("y", 0).coerceAtLeast(0),
                spanX = json.optInt("w", 1).coerceAtLeast(1),
                spanY = json.optInt("h", 1).coerceAtLeast(1),
                label = json.optStringOrNull("label"),
                app = if (type == Type.APP) LayoutApp.parse(json) else null,
                apps = (0 until appsJson.length()).mapNotNull { LayoutApp.parse(appsJson.opt(it)) },
                widgetProviderHint = json.optStringOrNull("widgetProviderHint"),
                widgetAppLabel = json.optStringOrNull("widgetAppLabel"),
                widgetKind = json.optStringOrNull("widgetKind"),
            )
        }
    }
}

private fun JSONObject.optStringOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).trim().takeIf { it.isNotEmpty() }

private fun JSONObject.optPositiveInt(name: String): Int? = optInt(name, 0).takeIf { it > 0 }
