package app.lawnchair.smartspace.glance

import kotlin.math.ceil
import org.json.JSONObject

/**
 * Fold Launcher: "rain soon" nowcast from Open-Meteo's 15-minute precipitation forecast.
 *
 * The decision part ([nowcast], [score]) is pure Kotlin so it can be unit tested; [parse] only
 * reads the JSON Open-Meteo returns for `minutely_15=precipitation,precipitation_probability`
 * with `timeformat=unixtime`.
 */
object GlanceRain {
    const val REFRESH_MS = 10 * 60_000L
    const val REFRESH_SOON_MS = 5 * 60_000L
    const val SLOT_MS = 15 * 60_000L
    const val SLOTS = 9

    /** At least this much precipitation in one 15-minute slot counts as rain. */
    const val MIN_MM = 0.2
    /** ...and, where the model gives one, at least this probability. */
    const val MIN_PROBABILITY = 50

    const val SCORE_START_30 = 7.5f
    const val SCORE_START_60 = 6f
    const val SCORE_RAINING = 4f
    const val SCORE_START_LATER = 4f

    private const val MINUTE = 60_000L

    // Met Office rates per hour (light < 2.5 mm/h, heavy >= 10 mm/h), per 15-minute slot.
    private const val MODERATE_MM = 0.625
    private const val HEAVY_MM = 2.5

    data class Slot(val end: Long, val mm: Double, val probability: Int?) {
        val wet get() = mm >= MIN_MM && (probability == null || probability >= MIN_PROBABILITY)
    }

    enum class Intensity { LIGHT, MODERATE, HEAVY }

    sealed interface Nowcast {
        val intensity: Intensity
        /** Total precipitation over the wet spell inside the forecast window. */
        val mm: Double

        data class Starting(val minutes: Long, override val intensity: Intensity, override val mm: Double) : Nowcast
        data class Stopping(val minutes: Long, override val intensity: Intensity, override val mm: Double) : Nowcast
        /** Raining for the whole window that is left; [minutes] is how much window that is. */
        data class Continuing(val minutes: Long, override val intensity: Intensity, override val mm: Double) : Nowcast
    }

    fun parse(json: String): List<Slot> {
        val block = JSONObject(json).optJSONObject("minutely_15") ?: return emptyList()
        val times = block.optJSONArray("time") ?: return emptyList()
        val mm = block.optJSONArray("precipitation") ?: return emptyList()
        val probability = block.optJSONArray("precipitation_probability")
        return buildList {
            for (i in 0 until times.length()) {
                if (mm.isNull(i)) continue
                val p = probability?.takeIf { i < it.length() && !it.isNull(i) }?.optInt(i)
                add(Slot(times.getLong(i) * 1000L, mm.optDouble(i, 0.0), p))
            }
        }.sortedBy { it.end }
    }

    /** What the next two hours look like from [now], or null when it stays dry. */
    fun nowcast(slots: List<Slot>, now: Long): Nowcast? {
        // Open-Meteo's 15-minute values are the precipitation of the preceding 15 minutes,
        // so the slot stamped 11:15 covers 11:00-11:15: the first stamp after now is the current slot.
        val ahead = slots.filter { it.end > now }
        if (ahead.isEmpty()) return null
        val current = ahead.first()
        val windowEnd = ahead.last().end
        if (current.wet) {
            val spell = ahead.takeWhile { it.wet }
            val firstDry = ahead.getOrNull(spell.size)
            val intensity = intensityOf(spell)
            val total = spell.sumOf { it.mm }
            return if (firstDry == null) {
                Nowcast.Continuing(minutesUntil(windowEnd, now), intensity, total)
            } else {
                // Rain stops where the first dry slot begins.
                Nowcast.Stopping(minutesUntil(firstDry.end - SLOT_MS, now), intensity, total)
            }
        }
        val firstWet = ahead.indexOfFirst { it.wet }
        if (firstWet < 0) return null
        val spell = ahead.drop(firstWet).takeWhile { it.wet }
        // Rain begins where the first wet slot begins.
        val begins = ahead[firstWet].end - SLOT_MS
        return Nowcast.Starting(minutesUntil(begins, now), intensityOf(spell), spell.sumOf { it.mm })
    }

    fun score(nowcast: Nowcast): Float = when (nowcast) {
        is Nowcast.Starting -> when {
            nowcast.minutes <= 30 -> SCORE_START_30
            nowcast.minutes <= 60 -> SCORE_START_60
            else -> SCORE_START_LATER
        }
        is Nowcast.Stopping, is Nowcast.Continuing -> SCORE_RAINING
    }

    /** Rain within the hour polls every 5 minutes, otherwise every 10. */
    fun refreshFor(nowcast: Nowcast?): Long =
        if (nowcast is Nowcast.Starting && nowcast.minutes <= 60) REFRESH_SOON_MS else REFRESH_MS

    private fun intensityOf(spell: List<Slot>): Intensity {
        val peak = spell.maxOfOrNull { it.mm } ?: 0.0
        return when {
            peak >= HEAVY_MM -> Intensity.HEAVY
            peak >= MODERATE_MM -> Intensity.MODERATE
            else -> Intensity.LIGHT
        }
    }

    private fun minutesUntil(t: Long, now: Long): Long =
        ceil((t - now) / MINUTE.toDouble()).toLong().coerceAtLeast(1)

    /** Open-Meteo URL for a rounded location (two decimals, about 1 km, so the cache key is stable). */
    fun url(lat: Double, lon: Double, ukModel: Boolean): String =
        "https://api.open-meteo.com/v1/forecast?latitude=${"%.2f".format(java.util.Locale.ROOT, lat)}" +
            "&longitude=${"%.2f".format(java.util.Locale.ROOT, lon)}" +
            "&minutely_15=precipitation,precipitation_probability&forecast_minutely_15=$SLOTS" +
            "&timeformat=unixtime" +
            if (ukModel) "&models=ukmo_seamless" else ""

    /** Roughly the British Isles, where the Met Office model covers 15-minute steps. */
    fun inUk(lat: Double, lon: Double): Boolean = lat in 49.5..61.0 && lon in -11.0..2.5
}
