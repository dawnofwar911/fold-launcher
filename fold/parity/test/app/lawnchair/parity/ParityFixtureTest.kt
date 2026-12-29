package app.lawnchair.parity

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Origami: the shared golden fixtures (docs/PARITY.md). Origami, Enhanced Glance and Enhanced Feed
 * keep byte-identical copies of fold/parity/fixtures/\*.json; each case's "expect" is the answer
 * all three must give. A failure lists every case that answered differently.
 */
class ParityFixtureTest {

    @Test fun glanceNotices() = check(
        "glance_notices.json",
        "walletAppName" to ParityFixtures::walletAppName,
        "classifyWallet" to ParityFixtures::classifyWallet,
        "flightCodeIn" to ParityFixtures::flightCodeIn,
        "parcelState" to ParityFixtures::parcelState,
    )

    @Test fun nowPlayingMatch() = check(
        "now_playing_match.json",
        "sameTrack" to ParityFixtures::sameTrack,
        "why" to ParityFixtures::why,
    )

    @Test fun feedRanker() = check(
        "feed_ranker.json",
        "cases" to ParityFixtures::rank,
    )

    private fun check(file: String, vararg sections: Pair<String, (JsonObject) -> JsonElement>) {
        val fixture = ParityFixtures.load(file)
        val failures = mutableListOf<String>()
        var count = 0
        for ((section, run) in sections) {
            val cases = fixture[section]?.jsonArray ?: error("$file has no \"$section\" section")
            cases.forEachIndexed { i, element ->
                val case = element.jsonObject
                val expected = case["expect"] ?: error("$file $section[$i] has no \"expect\"")
                val actual = runCatching { run(case) }.getOrElse { e -> failures += "$section[$i] threw $e"; return@forEachIndexed }
                count++
                if (actual != expected) {
                    val label = (case["name"] ?: case["text"] ?: case["packageName"])?.toString() ?: "#$i"
                    failures += "$section[$i] $label: expected $expected, got $actual"
                }
            }
        }
        println("parity: $file ${sections.joinToString { it.first }}: $count cases checked, ${failures.size} differ")
        if (failures.isNotEmpty()) fail("$file: ${failures.size} case(s) differ:\n" + failures.joinToString("\n"))
        assertTrue("$file has no cases", count > 0)
    }
}
