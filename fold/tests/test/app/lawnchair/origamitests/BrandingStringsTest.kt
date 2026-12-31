package app.lawnchair.origamitests

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 385 (Alex, 31 Dec): Settings › Home screen › Dock › Search bar widget read
 * "Cover Lawnchair · Inner Lawnchair". The per-screen summary prettified the stored id
 * ("lawnchair") instead of showing the option's label, which the fold build overrides to
 * "Origami". Stored ids and keys stay as they are (display only).
 *
 * Also guards the sweep: every string the app shows that names Lawnchair has an Origami override in
 * fold/res, in English and in each shipped locale, except the attribution ones (credits, the
 * sponsored search revenue share, importing a Lawnchair backup).
 */
class BrandingStringsTest {

    private val stringRe = Regex("""<string name="([^"]+)"([^>]*)>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

    /** Attribution or another app's name, kept as Lawnchair on purpose. */
    private val keepLawnchair = setOf(
        "search_provider_sponsored_description",
        "origami_credits_summary",
        "origami_credits_licence",
        "origami_credits_lawnchair_site",
        "origami_credits_lawnchair_contributors",
        // "Import Nova, One UI or Lawnchair again": a Lawnchair backup is another app's
        "origami_dev_reimport_summary",
        // Lawnchair only in the xliff example; the text is the app name argument
        "missing_usage_access_desc",
    )

    private fun root(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "fold/res/values/strings_origami_overrides.xml").isFile) return dir
            dir = dir.parentFile
        }
        error("repo root not found from ${File("").absolutePath}")
    }

    private fun strings(file: File): Map<String, Pair<String, String>> =
        stringRe.findAll(file.readText()).associate { it.groupValues[1] to (it.groupValues[2] to it.groupValues[3]) }

    private fun shown(text: String, name: String) =
        "Lawnchair" in text && name !in keepLawnchair &&
            // class names, ids and URLs, never shown
            !text.startsWith("app.lawnchair") && !text.contains("://")

    @Test fun ownSearchBarAndProviderOptionsReadOrigami() {
        val ours = strings(File(root(), "fold/res/values/strings_origami_overrides.xml"))
        assertEquals("Origami", ours["hotseat_mode_lawnchair"]?.second)
        assertEquals("Origami", ours["prediction_mode_lawnchair"]?.second)
        // The built-in At a Glance provider reads "Built-in", never Lawnchair
        assertEquals("Built-in", ours["smartspace_mode_lawnchair"]?.second)
    }

    @Test fun perScreenSummaryUsesTheOptionLabelNotTheStoredId() {
        val src = File(root(), "lawnchair/src/app/lawnchair/ui/preferences/destinations/OrigamiDiffers.kt").readText()
        assertTrue(src.contains("\"hotseat_mode\" -> HotseatMode.fromString(value).nameResourceId"))
        assertTrue(src.contains("is HotseatMode -> value.nameResourceId"))
        assertTrue(src.contains("modeLabel(key, value)?.let { return context.getString(it) }"))
    }

    @Test fun everyShownEnglishStringNamingLawnchairIsOverridden() {
        val root = root()
        val ours = strings(File(root, "fold/res/values/strings_origami_overrides.xml"))
        val missing = File(root, "lawnchair/res/values").listFiles { f -> f.extension == "xml" }!!
            .flatMap { strings(it).entries }
            .filter { (name, v) -> shown(v.second, name) && name !in ours }
            .map { it.key }
        assertTrue("Lawnchair shown without an Origami override: $missing", missing.isEmpty())
        for ((name, v) in ours) {
            if (name in keepLawnchair) continue
            assertTrue("$name still names Lawnchair: ${v.second}", "Lawnchair" !in v.second)
        }
    }

    @Test fun everyShippedLocaleIsOverriddenToo() {
        val root = root()
        val base = File(root, "lawnchair/res/values").listFiles { f -> f.extension == "xml" }!!
            .flatMap { strings(it).keys }.toSet()
        val missing = mutableListOf<String>()
        File(root, "lawnchair/res").listFiles { f -> f.isDirectory && f.name.startsWith("values-") }!!.forEach { dir ->
            val theirs = File(dir, "strings.xml").takeIf { it.isFile }?.let(::strings) ?: return@forEach
            val overrides = File(root, "fold/res/${dir.name}/strings_origami_overrides.xml")
                .takeIf { it.isFile }?.let(::strings).orEmpty()
            for ((name, v) in theirs) {
                // Only strings the app still declares (a translation of a removed string is never shown)
                if (name !in base || !shown(v.second, name)) continue
                if (name !in overrides) missing += "${dir.name}/$name"
            }
        }
        assertTrue("Locale strings naming Lawnchair without an override: $missing", missing.isEmpty())
    }
}
