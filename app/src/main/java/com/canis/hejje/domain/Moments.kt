package com.canis.hejje.domain

import java.util.Locale

/**
 * A moment the user marked: when, where (null: the GPS had no position yet) and what it was. [kind] is one of
 * [Moments.KINDS], the user's own word, or empty while nothing was said yet. [speed] (m/s) and [rpm] are what was
 * measured then, null when it was not.
 */
data class Moment(
    val id: Long,
    val uuid: String,
    val kind: String,
    val name: String,
    val note: String,
    val lat: Double?,
    val lon: Double?,
    val time: Long,
    val speed: Float? = null,
    val rpm: Float? = null,
)

/** The rules for moments: their kinds, which trip they belong to, and finding them again. */
object Moments {
    // Stored: never rename one. Food and coffee are written as the stops of before were.
    const val FOOD = "food"
    const val COFFEE = "coffee"
    const val FUEL = "fuel"
    const val VIEW = "view"
    const val CAR = "car"
    const val BLOCKED = "blocked"
    const val UNSAID = ""
    val KINDS = listOf(FOOD, COFFEE, FUEL, VIEW, CAR, BLOCKED)

    /** The longest own kind, name and note that are kept. */
    const val MAX_KIND = 40
    const val MAX_NAME = 80
    const val MAX_NOTE = 2_000

    /** [word] as it is stored: one of [KINDS] whatever its capitals, else the user's own word on one line. */
    fun kindOf(word: String): String {
        val w = word.trim().replace(Regex("\\s+"), " ").take(MAX_KIND).trim()
        return KINDS.firstOrNull { it.equals(w, ignoreCase = true) } ?: w
    }

    /** The user's own kinds among [used] (latest first), each once; "temple" and "Temple" are one, written as last. */
    fun own(used: List<String>): List<String> = used.map(::kindOf).filter { it.isNotEmpty() && it !in KINDS }.distinctBy { it.lowercase(Locale.ROOT) }

    /** Those marked while the trip was on. They are kept by time, so a trip trimmed, split or joined needs no change to them. */
    fun during(all: List<Moment>, start: Long, end: Long): List<Moment> = all.filter { it.time in start..end }.sortedBy { it.time }

    /** Where the drive was at [time]: null when it was not recorded then, or never had a position. */
    fun placeAt(segments: List<Segment>, time: Long): Pair<Double, Double>? {
        val s = segments.firstOrNull { time in it.start..it.end } ?: return null
        val r = s.data.route
        if (r.size == 0) return null
        val i = r.indexAt((time - s.start) / 1000f)
        return r.latAt(i) to r.lonAt(i)
    }

    /** Whether every word of [query] begins a word of what is known about it: [texts] holds its kind, name, note, place and date. */
    fun matches(query: String, texts: List<String>): Boolean {
        val words = texts.flatMap { it.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{M}\\p{N}]+")) }.filter { it.isNotEmpty() }
        return query.lowercase(Locale.ROOT).split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }.all { q -> words.any { it.startsWith(q) } }
    }
}
