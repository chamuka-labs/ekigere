package io.github.chamukalabs.ekigere.core

import java.security.MessageDigest

/** Worse than this, a position cannot say which patch of ground was seen. */
const val EVIDENCE_ACCURACY_M = 25f
const val CLUSTER_RADIUS_M = 40.0
const val AVOID_RADIUS_M = 50.0
const val MIN_THIN_SIGHTINGS = 3

/** Two sightings closer than this are one place. */
const val SAME_PLACE_M = 5.0
const val RULES_MODEL = "rules v1"
private const val ID_HASH_CHARS = 16

enum class Sign { THIN, WET, EROSION, STANDING_WATER }

enum class FlagKind(val key: String) {
    WET_THIN("wet_thin"),
    EROSION_WATER("erosion_water"),
    THIN_SPREAD("thin_spread"),
    AVOID_AREA("avoid_area"),
}

private val KEYWORDS = mapOf(
    Sign.THIN to listOf("thin grass", "thin", "sparse", "patchy", "bare", "bare soil", "bare ground", "overgrazed"),
    Sign.WET to listOf("wet", "mud", "muddy", "swamp", "swampy", "boggy", "soggy", "waterlogged", "puddle", "puddles"),
    Sign.EROSION to listOf("erosion", "eroded", "eroding", "gully", "gullies", "washout", "washed out", "rill", "rills"),
    Sign.STANDING_WATER to listOf("standing water", "pond", "puddle", "puddles", "flooded", "waterlogged", "pooling"),
)

private val TAG_SIGNS = mapOf(
    LandTag.THIN_GRASS to setOf(Sign.THIN),
    LandTag.BARE_SOIL to setOf(Sign.THIN),
    LandTag.STANDING_WATER to setOf(Sign.WET, Sign.STANDING_WATER),
    LandTag.EROSION to setOf(Sign.EROSION),
)

/** One observation that counts as evidence, with the signs seen there. */
data class Sighting(val id: String, val at: LatLon, val signs: Set<Sign>)

fun signsInText(text: String): Set<Sign> {
    val lower = text.lowercase()
    val found = KEYWORDS.filterValues { words -> words.any { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(lower) } }.keys
    return if (Sign.STANDING_WATER in found) found + Sign.WET else found
}

/** Only what the owner wrote or tagged, or a suggestion they accepted or corrected. */
fun sightings(state: LandState): List<Sighting> {
    val accepted = state.suggestions.values.filter { it.source != SuggestionSource.FLAG && it.isConfirmed() }
    return state.observations.values.mapNotNull { obs ->
        val position = obs.position?.takeIf { it.accuracyM <= EVIDENCE_ACCURACY_M } ?: return@mapNotNull null
        val confirmed = accepted.filter { obs.id in it.evidence }
        val tags = obs.tags + confirmed.mapNotNull { it.confirmedTag() }
        val texts = listOf(obs.note) + confirmed.filter { it.source == SuggestionSource.TRANSCRIPT }.map { it.confirmedText() }
        val signs = tags.flatMap { TAG_SIGNS[it].orEmpty() }.toSet() + texts.flatMap(::signsInText)
        if (signs.isEmpty()) null else Sighting(obs.id, position.point, signs)
    }.sortedBy { it.id }
}

private fun Suggestion.isConfirmed() = decision?.verdict == Verdict.ACCEPTED || decision?.verdict == Verdict.CORRECTED
private fun Suggestion.confirmedTag() = decision?.correctedTag ?: tag
private fun Suggestion.confirmedText() = decision?.correctedText ?: text

/** New flags only: rerunning on the same state returns nothing, and a decided flag is never raised again. */
fun findFlags(state: LandState): List<Event.Suggested> {
    val all = sightings(state)
    val candidates = thinFlags(all) + erosionFlags(all) + avoidFlags(state)
    val existing = state.suggestions.values.filter { it.source == SuggestionSource.FLAG }
    return candidates.filter { candidate -> existing.none { sameArea(it, candidate) } }
}

/** A cluster that grew is the same area; a new patch that only shares a wet sighting is not. */
private fun sameArea(old: Suggestion, new: Event.Suggested): Boolean {
    if (old.id == new.id) return true
    val kind = new.id.substringBefore(':')
    val clustered = kind != "flag-${FlagKind.AVOID_AREA.key}"
    val shared = old.evidence.count(new.evidence::contains)
    return clustered && old.id.substringBefore(':') == kind && shared * 2 >= new.evidence.size
}

private fun near(a: Sighting, b: Sighting) = Geo.distanceM(a.at, b.at) <= CLUSTER_RADIUS_M

/** Seeds with the most thin sightings around them go first, so the densest patch forms one flag. */
private fun thinFlags(all: List<Sighting>): List<Event.Suggested> {
    val thin = all.filter { Sign.THIN in it.signs }
    val wet = all.filter { Sign.WET in it.signs }
    val used = mutableSetOf<String>()
    val seeds = thin.sortedWith(compareByDescending<Sighting> { s -> thin.count { near(s, it) } }.thenBy { it.id })
    return seeds.mapNotNull { seed ->
        if (seed.id in used) return@mapNotNull null
        val group = thin.filter { it.id !in used && near(seed, it) }
        val wetNear = wet.filter { near(seed, it) && it.id !in group.map(Sighting::id) }
        val wetInGroup = group.any { Sign.WET in it.signs }
        val flag = when {
            group.size >= MIN_THIN_SIGHTINGS && (wetNear.isNotEmpty() || wetInGroup) -> flag(
                FlagKind.WET_THIN, group + wetNear,
                "Thin grass or bare soil was noted ${group.size} times here, with signs of wet ground. Please check this area.",
            )
            places(group) >= MIN_THIN_SIGHTINGS -> flag(
                FlagKind.THIN_SPREAD, group,
                "Thin grass or bare soil was noted in ${places(group)} places close together. Please check this area.",
            )
            else -> null
        }
        flag?.also { used += group.map(Sighting::id) }
    }
}

private fun erosionFlags(all: List<Sighting>): List<Event.Suggested> {
    val erosion = all.filter { Sign.EROSION in it.signs }
    val water = all.filter { Sign.STANDING_WATER in it.signs }
    val used = mutableSetOf<String>()
    return erosion.mapNotNull { seed ->
        if (seed.id in used) return@mapNotNull null
        val group = erosion.filter { it.id !in used && near(seed, it) }
        val waterNear = water.filter { near(seed, it) }
        if (waterNear.isEmpty()) return@mapNotNull null
        used += group.map(Sighting::id)
        flag(FlagKind.EROSION_WATER, group + waterNear, "Erosion and standing water were noted close together. Please check this area.")
    }
}

private fun avoidFlags(state: LandState): List<Event.Suggested> {
    val avoids = state.observations.values.filter { it.marker == MarkerType.AVOID && it.position != null }.sortedBy { it.id }
    val areas = state.areas.values.sortedBy { it.id }
    return areas.flatMap { area ->
        avoids.filter { touches(area.current.outline, it.position!!.point) }.map { avoid ->
            Event.Suggested(
                id = flagId(FlagKind.AVOID_AREA, listOf(area.id, avoid.id)),
                source = SuggestionSource.FLAG,
                text = "This area includes an AVOID marker. Please check ${area.name} before using it.",
                evidence = listOf(avoid.id),
                model = RULES_MODEL,
                at = avoid.position!!.point,
            )
        }
    }
}

/** True when a circle of [AVOID_RADIUS_M] around [point] is inside or crosses the outline. */
fun touches(outline: List<LatLon>, point: LatLon): Boolean {
    if (outline.size < 3) return false
    if (inside(outline, point)) return true
    return outline.indices.any { i -> Geo.distanceToSegmentM(point, outline[i], outline[(i + 1) % outline.size]) <= AVOID_RADIUS_M }
}

/** Ray casting in local metres around the point. */
fun inside(outline: List<LatLon>, point: LatLon): Boolean {
    val local = outline.map { Geo.toLocal(point, it) }
    var crossings = 0
    for (i in local.indices) {
        val (x1, y1) = local[i]
        val (x2, y2) = local[(i + 1) % local.size]
        if ((y1 > 0) != (y2 > 0) && x1 + (0 - y1) * (x2 - x1) / (y2 - y1) > 0) crossings++
    }
    return crossings % 2 == 1
}

/** Sightings closer than [SAME_PLACE_M] to an already counted one are the same place. */
fun places(group: List<Sighting>): Int {
    val counted = mutableListOf<LatLon>()
    group.forEach { s -> if (counted.none { Geo.distanceM(it, s.at) < SAME_PLACE_M }) counted += s.at }
    return counted.size
}

private fun flag(kind: FlagKind, evidence: List<Sighting>, text: String): Event.Suggested {
    val unique = evidence.distinctBy { it.id }.sortedBy { it.id }
    return Event.Suggested(
        id = flagId(kind, unique.map { it.id }),
        source = SuggestionSource.FLAG,
        text = text,
        evidence = unique.map { it.id },
        model = RULES_MODEL,
        at = Geo.centroid(unique.map { it.at }),
    )
}

fun flagId(kind: FlagKind, parts: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(parts.sorted().joinToString("\n").toByteArray())
    return "flag-${kind.key}:" + digest.joinToString("") { "%02x".format(it) }.take(ID_HASH_CHARS)
}
