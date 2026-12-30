package com.canis.hejje.domain

/**
 * What the standard fault codes mean, from a list that comes with the app (`tools/data/codes.py`): nothing is
 * looked up online. A code that is not in it was made up by the car's maker and means something else on
 * every make, so nothing is said about it.
 */
class FaultCodes(text: String) {
    /** [title] is the standard's own name; [plain] says it in plain words, null when only the name is known. */
    class Meaning(val title: String, val plain: String?) {
        /** One sentence of it, to be said aloud. */
        val short: String get() = (plain ?: title).substringBefore(". ").trimEnd('.')
    }

    private val meanings: Map<String, Meaning>

    init {
        val lines = text.split('\n')
        val end = lines.indexOf("")
        val plain = lines.subList(0, end)
        meanings = lines.subList(end + 1, lines.size).filter { '\t' in it }.associate { l ->
            val (key, title) = l.split('\t', limit = 2)
            key.take(5) to Meaning(title, key.drop(5).toIntOrNull()?.let(plain::getOrNull))
        }
    }

    val size get() = meanings.size

    /** Adapters may add the kind of fault ("P0420-00") or write small letters. */
    fun of(code: String): Meaning? = meanings[code.trim().uppercase().take(5)]

    companion object {
        /** The second digit says whose code it is: 0 is the standard's, 1 the maker's; 2 is the standard's for P only, and 3 the maker's up to P33. */
        fun ofMaker(code: String): Boolean = code.trim().uppercase().let { c -> c.length >= 3 && (c[1] == '1' || c[1] == '2' && c[0] != 'P' || c[1] == '3' && c[0] == 'P' && c[2] < '4') }
        /** The cylinder a misfire code is about (P0301 to P0312). */
        fun misfireOf(code: String): Int? = code.trim().uppercase().take(5).takeIf { it.startsWith("P03") }?.drop(3)?.toIntOrNull()?.takeIf { it in 1..12 }
        const val FILE = "codes.txt"
        @Volatile private var known: FaultCodes? = null
        fun load(read: () -> String): FaultCodes = known ?: FaultCodes(read()).also { known = it }
    }
}
