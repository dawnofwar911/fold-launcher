/*
 * Copyright (C) 2026 dawnofwar911
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.smartspace.glance

/**
 * Origami: a Glance card's subtitle (or 2-row support line) as whole parts with priorities and
 * short forms (Enhanced Glance's `subtitleParts` / `supportParts`, docs/ENHANCED_APPS.md "Subtitle
 * parts"), fitted to the exact room it is drawn in by shortening or dropping whole parts, never by
 * cutting inside one with "…".
 *
 * Pure Kotlin, the same rule as Enhanced Glance's reference `GlanceSubtitle.fit` / `fitAfter`:
 * the width of a text comes from a function the caller passes (the TextView's own paint on the
 * device, one unit per character in tests).
 */
object GlanceSubtitle {

    /** Between the parts; the same as [GlanceBold.SEPARATOR]. */
    const val SEPARATOR = " · "

    /** The point of the card: kept whenever anything is. */
    const val HIGH = 3

    /** Worth showing; dropped only after every [LOW] part. */
    const val MEDIUM = 2

    /** A detail that goes first when room is short. */
    const val LOW = 1

    /** Never dropped. */
    const val LEAD = 100

    /** One piece of a line; [short] says the same thing shorter (null: none). Higher [priority] is kept longer. */
    data class Part(val text: String, val short: String? = null, val priority: Int = MEDIUM)

    /** A part, or null for a blank [text]; a [short] that is blank or no shorter is left out. */
    fun part(text: CharSequence?, short: CharSequence? = null, priority: Int = MEDIUM): Part? {
        val t = text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val s = short?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length < t.length }
        return Part(t, s, priority)
    }

    /** The whole line, every part in full. */
    fun join(parts: List<Part>): String = parts.joinToString(SEPARATOR) { it.text }

    /**
     * [parts] while they still describe [text] (their [join] is exactly it), else null: anything
     * that rewrote the line after it was read (a preview's "Sample · ") gets its plain text.
     */
    fun partsFor(text: CharSequence?, parts: List<Part>?): List<Part>? {
        if (parts.isNullOrEmpty() || text == null) return null
        return parts.takeIf { join(it) == text.toString() }
    }

    /**
     * Origami (EG PR #69, 2 Jan 2027): a plain line that came without parts but is joined like
     * them ([SEPARATOR] between pieces) as parts, so it too loses whole pieces rather than being
     * cut mid-word: the first piece is kept longest ([HIGH]), the later ones go first. Null when
     * it is one piece.
     */
    fun partsOf(text: CharSequence?): List<Part>? {
        val pieces = text?.toString()?.split(SEPARATOR)?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return null
        if (pieces.size < 2) return null
        return pieces.mapIndexed { i, t -> Part(t, null, if (i == 0) HIGH else MEDIUM) }
    }

    /**
     * The last resort for one piece still wider than [maxWidth]: cut after its last whole word that
     * fits, with "…", never inside a word. [text] itself when it fits, or when not even its first
     * word does (the view's own end "…" then).
     */
    fun wholeWords(text: String, maxWidth: Float, measure: (String) -> Float): String {
        if (measure(text) <= maxWidth) return text
        val words = text.split(' ').filter { it.isNotEmpty() }
        for (n in words.size - 1 downTo 1) {
            val cut = words.take(n).joinToString(" ").trimEnd(',', ';', ':', '·', '-', ' ') + "…"
            if (measure(cut) <= maxWidth) return cut
        }
        return text
    }

    /**
     * The line that fits [maxWidth] (in [measure]'s units), from whole parts only. [lead] goes in
     * front and is always kept (a 2-row card's title rest); with a lead every part may go.
     *
     * 1. Lowest priority first (the later one of equal priority): use its short form when it has
     *    one, else drop it whole. Without a lead the last part is never dropped; if it is still too
     *    wide it is returned as it is (the view's end ellipsis is the last resort).
     * 2. Then put back what still fits: dropped parts, highest priority first (short form when they
     *    have one), then full text for shortened parts, highest priority first.
     */
    fun fit(parts: List<Part>, maxWidth: Float, measure: (String) -> Float, lead: String? = null): String =
        fitWith(parts, maxWidth, measure, lead, withLead = true)

    /** [fit] with [lead] measured in front but left out of the result: the parts that fit after it. */
    fun fitAfter(parts: List<Part>, maxWidth: Float, measure: (String) -> Float, lead: String?): String =
        fitWith(parts, maxWidth, measure, lead, withLead = false)

    private fun fitWith(parts: List<Part>, maxWidth: Float, measure: (String) -> Float, lead: String?, withLead: Boolean): String {
        val head = lead?.trim()?.takeIf { it.isNotEmpty() }
        if (parts.isEmpty()) return if (withLead) head.orEmpty() else ""
        val n = parts.size
        val kept = BooleanArray(n) { true }
        val short = BooleanArray(n) { false }
        fun pieces(): List<String> = buildList {
            for (i in 0 until n) if (kept[i]) add(if (short[i]) parts[i].short ?: parts[i].text else parts[i].text)
        }
        fun render(): String = (listOfNotNull(head) + pieces()).joinToString(SEPARATOR)
        fun result(): String = if (withLead) render() else pieces().joinToString(SEPARATOR)
        fun fits() = measure(render()) <= maxWidth
        val dropOrder = (0 until n).sortedWith(compareBy<Int>({ parts[it].priority }, { -it }))
        var dropped = false
        while (!fits()) {
            val i = dropOrder.firstOrNull { kept[it] } ?: break
            if (!short[i] && parts[i].short != null) {
                short[i] = true
                continue
            }
            if (head == null && kept.count { it } <= 1) break
            kept[i] = false
            dropped = true
        }
        if (!fits()) return result()
        if (dropped) {
            for (i in dropOrder.reversed()) {
                if (kept[i]) continue
                kept[i] = true
                short[i] = parts[i].short != null
                if (!fits()) {
                    kept[i] = false
                    short[i] = false
                }
            }
        }
        for (i in dropOrder.reversed()) {
            if (!kept[i] || !short[i]) continue
            short[i] = false
            if (!fits()) short[i] = true
        }
        return result()
    }

    /** Parts that only repeat [eyebrow] ("Premier League" under the "Premier League" eyebrow) are left out. */
    fun withoutRepeat(parts: List<Part>, eyebrow: String?): List<Part> {
        val e = eyebrow?.trim()?.takeIf { it.isNotEmpty() } ?: return parts
        return parts.filterNot { it.text.trim().equals(e, ignoreCase = true) }
    }

    /**
     * A title is never split: it may shrink one text step ([basePx] − [stepPx]) when it is wider
     * than [room] at [basePx], and ellipsizes at the end only after that. [measureAt] is the
     * title's width at a text size.
     */
    fun titleSize(basePx: Float, stepPx: Float, room: Float, measureAt: (Float) -> Float): Float {
        if (room <= 0f || basePx <= 0f) return basePx
        return if (measureAt(basePx) <= room) basePx else (basePx - stepPx).coerceAtLeast(1f)
    }
}
