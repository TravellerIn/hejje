package com.canis.hejje.data

import com.canis.hejje.domain.ExtraSums
import com.canis.hejje.domain.Extras
import com.canis.hejje.domain.HejjeJson
import com.canis.hejje.domain.LandCover
import com.canis.hejje.domain.Saved
import com.canis.hejje.domain.SavedWild
import com.canis.hejje.replay.Weather
import kotlinx.serialization.builtins.ListSerializer

/** What a trip's extras hold, as it is written down; the phone and the desktop read the same. */
object ExtraForm {
    val SPANS = ListSerializer(Extras.Span.serializer())
    val HOURS = ListSerializer(Weather.Hour.serializer())
    val CUTS = ListSerializer(LandCover.Cut.serializer())

    fun spans(json: String?): List<Extras.Span> = json?.let { HejjeJson.decodeFromString(SPANS, it) }.orEmpty()
    fun hours(json: String?): List<Weather.Hour> = json?.let { HejjeJson.decodeFromString(HOURS, it) }.orEmpty()
    fun cuts(json: String?): List<LandCover.Cut> = json?.let { HejjeJson.decodeFromString(CUTS, it) }.orEmpty()
    fun wild(json: String?): SavedWild? = json?.let { HejjeJson.decodeFromString(SavedWild.serializer(), it) }
    fun spansJson(v: List<Extras.Span>): String = HejjeJson.encodeToString(SPANS, v)
    fun hoursJson(v: List<Weather.Hour>): String = HejjeJson.encodeToString(HOURS, v)
    fun cutsJson(v: List<LandCover.Cut>): String = HejjeJson.encodeToString(CUTS, v)
    fun wildJson(v: SavedWild): String = HejjeJson.encodeToString(SavedWild.serializer(), v)

    /** Throws when this version cannot read it. */
    fun check(kind: String, json: String) { when (kind) { Extras.WILD -> wild(json); Extras.WEATHER -> hours(json); Extras.GROUND -> cuts(json); else -> spans(json) } }

    /** What Insights counts of it, read once. */
    fun parts(s: Saved): Any? = if (s.state != Extras.DONE) emptyList<Any>() else if (s.kind == Extras.WILD) wild(s.body)?.places else spans(s.body)

    /** [part]: the times a trip's kind was worked out for, and what [parts] made of it. */
    @Suppress("UNCHECKED_CAST")
    fun summed(trips: Map<Long, Pair<Long, Long>>, part: (Long, String) -> Triple<Long, Long, Any?>?): ExtraSums = ExtraSums.of(trips.map { (id, time) ->
        val (start, end) = time
        fun of(kind: String) = part(id, kind)?.takeIf { it.first <= start && it.second >= end }?.third as List<Any>?
        ExtraSums.Companion.Trip(
            id, (of(Extras.ROAD) as List<Extras.Span>?)?.let { Extras.clip(it, start, end) }, (of(Extras.LAND) as List<Extras.Span>?).orEmpty().let { Extras.clip(it, start, end) },
            (of(Extras.WILD) as List<SavedWild.Place>?).orEmpty().filter { it.t.first() < end && it.t.last() > start },
        )
    })
    fun summed(trips: Map<Long, Pair<Long, Long>>, saved: Map<Long, List<Saved>>): ExtraSums = summed(trips) { id, kind -> saved[id]?.firstOrNull { it.kind == kind && it.state != Extras.WAITING }?.let { Triple(it.from, it.to, parts(it)) } }
}

/** What is known of [kind] for the whole trip from [start] to [end], read; null when it is not (yet), or there was nothing. */
fun <T> Map<String, Saved>.held(kind: String, start: Long, end: Long, read: (String?) -> T?): T? =
    this[kind]?.takeIf { it.state == Extras.DONE && it.fits(start, end) }?.let { s -> runCatching { read(s.body) }.getOrNull() }
