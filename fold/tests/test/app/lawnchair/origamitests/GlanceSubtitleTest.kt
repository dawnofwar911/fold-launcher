package app.lawnchair.origamitests

import app.lawnchair.smartspace.glance.GlanceSubtitle
import app.lawnchair.smartspace.glance.GlanceSubtitle.HIGH
import app.lawnchair.smartspace.glance.GlanceSubtitle.LOW
import app.lawnchair.smartspace.glance.GlanceSubtitle.MEDIUM
import app.lawnchair.smartspace.glance.GlanceSubtitle.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Subtitle parts (Enhanced Glance subtitleParts / supportParts, docs/ENHANCED_APPS.md): Origami's
 * fit of a Glance line to its exact width, the same rule as EG's reference GlanceSubtitle.fit.
 * Widths are in characters (every character 1 wide). Examples are the two cover-screen cards
 * from the EG note of 2026-12-31 ("London & South…", "dark until 8…").
 */
class GlanceSubtitleTest {

    private val measure: (String) -> Float = { it.length.toFloat() }

    // Commute card: title "Leave now for work"
    private val commute = listOf(
        Part("1 h 6 min to work", short = "1 h 6 min", priority = HIGH),
        Part("dark till 8:05 am", short = "dark till 8:05", priority = LOW),
    )

    // Weather warning: title "Yellow warning · Snow from Fri 3 am"
    private val warning = listOf(Part("London & South East", priority = LOW))
    private val warningMore = listOf(Part("London & South East", priority = LOW), Part("+2 more", priority = MEDIUM))

    private fun assertWholeParts(out: String, parts: List<Part>, lead: String? = null) {
        assertTrue(out, !out.contains('…'))
        out.split(GlanceSubtitle.SEPARATOR).filter { it.isNotEmpty() }.forEach { piece ->
            assertTrue("'$piece' in '$out'", piece == lead || parts.any { it.text == piece || it.short == piece })
        }
    }

    @Test
    fun commuteInFullWhenItFits() {
        assertEquals("1 h 6 min to work · dark till 8:05 am", GlanceSubtitle.fit(commute, 40f, measure))
    }

    @Test
    fun commuteShortensTheLowPartFirst() {
        // full 37; with "dark till 8:05" 34
        assertEquals("1 h 6 min to work · dark till 8:05", GlanceSubtitle.fit(commute, 35f, measure))
    }

    @Test
    fun commuteDropsTheLowPartWholeThenKeepsTheDrive() {
        assertEquals("1 h 6 min to work", GlanceSubtitle.fit(commute, 30f, measure))
        // Not "1 h 6 min · dark till 8:05" (26): the point of the card keeps its full text
        assertEquals("1 h 6 min to work", GlanceSubtitle.fit(commute, 26f, measure))
    }

    @Test
    fun commuteLastPartShortenedButNeverDropped() {
        assertEquals("1 h 6 min", GlanceSubtitle.fit(commute, 12f, measure))
        assertEquals("1 h 6 min", GlanceSubtitle.fit(commute, 2f, measure))
    }

    @Test
    fun commute24HourClockWithoutShortForm() {
        val parts = listOf(Part("1 h 6 min to work", short = "1 h 6 min", priority = HIGH), Part("dark till 08:05", priority = LOW))
        assertEquals("1 h 6 min to work · dark till 08:05", GlanceSubtitle.fit(parts, 35f, measure))
        assertEquals("1 h 6 min to work", GlanceSubtitle.fit(parts, 34f, measure))
    }

    @Test
    fun oneRowWarningKeepsTheRegionWholeOrNotAtAll() {
        // 1-row: the title carries the warning; the subtitle is only the region, which is the last part
        assertEquals("London & South East", GlanceSubtitle.fit(warning, 30f, measure))
        // Too narrow: shown whole and the TextView's end ellipsis is the last resort (never dropped)
        assertEquals("London & South East", GlanceSubtitle.fit(warning, 10f, measure))
    }

    @Test
    fun twoRowWarningDropsTheRegionAfterTheTitleRest() {
        // 2-row: support = title rest "Snow from Fri 3 am" (18) · parts
        val lead = "Snow from Fri 3 am"
        assertEquals("Snow from Fri 3 am", GlanceSubtitle.fit(warning, 30f, measure, lead))
        assertEquals("Snow from Fri 3 am · London & South East", GlanceSubtitle.fit(warning, 45f, measure, lead))
        assertEquals("", GlanceSubtitle.fitAfter(warning, 30f, measure, lead))
    }

    @Test
    fun twoRowWarningWithMoreKeepsMoreBeforeTheRegion() {
        val lead = "Snow from Fri 3 am"
        // "Snow from Fri 3 am · +2 more" is 28
        assertEquals("Snow from Fri 3 am · +2 more", GlanceSubtitle.fit(warningMore, 30f, measure, lead))
        assertEquals("+2 more", GlanceSubtitle.fitAfter(warningMore, 30f, measure, lead))
        assertEquals("Snow from Fri 3 am", GlanceSubtitle.fit(warningMore, 20f, measure, lead))
    }

    @Test
    fun droppedPartComesBackWhenItFitsAgain() {
        val parts = listOf(Part("aaaaaaaaaa", priority = HIGH), Part("bbbbbbbbbbbbbbbbbbbb", priority = LOW), Part("ccc", priority = LOW))
        assertEquals("aaaaaaaaaa · ccc", GlanceSubtitle.fit(parts, 20f, measure))
    }

    @Test
    fun equalPriorityDropsTheLaterPartFirst() {
        assertEquals("aaaa", GlanceSubtitle.fit(listOf(Part("aaaa"), Part("bbbb")), 6f, measure))
    }

    @Test
    fun separatorIsCounted() {
        val parts = listOf(Part("ab", priority = HIGH), Part("cd", priority = LOW))
        assertEquals("ab", GlanceSubtitle.fit(parts, 6f, measure))
        assertEquals("ab · cd", GlanceSubtitle.fit(parts, 7f, measure))
    }

    @Test
    fun neverAnEllipsisOrAPieceOfAPartAtAnyWidth() {
        for (width in 0..60) {
            assertWholeParts(GlanceSubtitle.fit(commute, width.toFloat(), measure), commute)
            assertWholeParts(GlanceSubtitle.fit(warningMore, width.toFloat(), measure, "Snow from Fri 3 am"), warningMore, "Snow from Fri 3 am")
            val out = GlanceSubtitle.fit(commute, width.toFloat(), measure)
            assertTrue("last part kept at $width", out.isNotEmpty())
        }
    }

    @Test
    fun widerRoomNeverShowsLess() {
        // Refit on width change (fold/unfold, Normal/Full): more room never shows a shorter line
        var last = 0
        for (width in 0..60) {
            val len = GlanceSubtitle.fit(commute, width.toFloat(), measure).length
            assertTrue("width $width", len >= last)
            last = len
        }
    }

    @Test
    fun repeatsOfTheEyebrowAreLeftOut() {
        val parts = listOf(Part("8:45pm", priority = HIGH), Part("Premier League", priority = LOW))
        assertEquals(listOf(parts[0]), GlanceSubtitle.withoutRepeat(parts, "premier league"))
        assertEquals(parts, GlanceSubtitle.withoutRepeat(parts, null))
    }

    @Test
    fun partsOnlyWhileTheyDescribeTheLine() {
        val line = GlanceSubtitle.join(commute)
        assertEquals("1 h 6 min to work · dark till 8:05 am", line)
        assertEquals(commute, GlanceSubtitle.partsFor(line, commute))
        assertNull(GlanceSubtitle.partsFor("Sample · $line", commute))
        assertNull(GlanceSubtitle.partsFor(line, emptyList()))
        assertNull(GlanceSubtitle.partsFor(null, commute))
    }

    @Test
    fun plainLineLosesWholePiecesNeverPartOfAWord() {
        // EG PR #69: a line sent without parts but joined like them drops whole pieces, the later first
        val line = "Premier League · Etihad · 4:30 pm"
        val parts = GlanceSubtitle.partsOf(line)!!
        assertEquals(listOf("Premier League", "Etihad", "4:30 pm"), parts.map { it.text })
        assertEquals(HIGH, parts[0].priority)
        assertEquals("Premier League · Etihad", GlanceSubtitle.fit(parts, 24f, measure))
        assertNull(GlanceSubtitle.partsOf("Just one piece"))
        assertNull(GlanceSubtitle.partsOf(null))
        // One piece still too wide: cut after a whole word, never inside one
        assertEquals("Team meeting with…", GlanceSubtitle.wholeWords("Team meeting with product", 20f, measure))
        assertEquals("Team meeting with product", GlanceSubtitle.wholeWords("Team meeting with product", 30f, measure))
        // Not even the first word fits: left to the view (its end "…")
        assertEquals("Supercalifragilistic", GlanceSubtitle.wholeWords("Supercalifragilistic", 5f, measure))
    }

    @Test
    fun partHelper() {
        assertNull(GlanceSubtitle.part(" "))
        assertNull(GlanceSubtitle.part("abc", short = "abcd")!!.short)
        assertEquals("ab", GlanceSubtitle.part("abc", short = "ab", priority = LOW)!!.short)
        assertEquals(MEDIUM, GlanceSubtitle.part("abc")!!.priority)
    }

    @Test
    fun emptyParts() {
        assertEquals("", GlanceSubtitle.fit(emptyList(), 10f, measure))
        assertEquals("lead", GlanceSubtitle.fit(emptyList(), 10f, measure, lead = "lead"))
        assertEquals("", GlanceSubtitle.fitAfter(emptyList(), 10f, measure, lead = "lead"))
    }

    @Test
    fun titleShrinksOneStepOnlyThenEllipsizes() {
        // "Yellow warning · Snow from Fri 3 am" (35 chars); width = chars × size / 18
        val title = "Yellow warning · Snow from Fri 3 am"
        val at: (Float) -> Float = { px -> title.length * px / 18f }
        assertEquals(18f, GlanceSubtitle.titleSize(18f, 2f, 40f, at), 0f)
        assertEquals(16f, GlanceSubtitle.titleSize(18f, 2f, 33f, at), 0f)
        // Much too narrow: still only one step (then the end "…")
        assertEquals(16f, GlanceSubtitle.titleSize(18f, 2f, 10f, at), 0f)
        assertEquals(18f, GlanceSubtitle.titleSize(18f, 2f, 0f, at), 0f)
    }
}
