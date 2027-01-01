package io.github.chamukalabs.ekigere

import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.FlagKind
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.LandTag
import io.github.chamukalabs.ekigere.core.LatLon
import io.github.chamukalabs.ekigere.core.MarkerType
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.OutlineMethod
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.Sign
import io.github.chamukalabs.ekigere.core.SuggestionSource
import io.github.chamukalabs.ekigere.core.Verdict
import io.github.chamukalabs.ekigere.core.findFlags
import io.github.chamukalabs.ekigere.core.inside
import io.github.chamukalabs.ekigere.core.signsInText
import io.github.chamukalabs.ekigere.core.touches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** About 11 m of latitude. */
private const val STEP = 0.0001

class RulesTest {
    private val events = mutableListOf<Event>()

    private fun state() = LandState.of(events.mapIndexed { i, e -> Recorded(i + 1L, i * 1000L, e) })

    private fun at(north: Int, east: Int = 0, accuracy: Float = 5f) =
        Position(0.5 + north * STEP, 0.7 + east * STEP, accuracy)

    private fun photo(id: String, position: Position?, vararg tags: LandTag, note: String = "") {
        events += Event.Observed(id, "w", ObservationKind.PHOTO, position)
        if (tags.isNotEmpty() || note.isNotEmpty()) events += Event.Annotated(id, note, tags.toSet())
    }

    private fun voice(id: String, position: Position?) {
        events += Event.Observed(id, "w", ObservationKind.VOICE, position)
    }

    private fun avoid(id: String, position: Position) {
        events += Event.Observed(id, "w", ObservationKind.MARKER, position, marker = MarkerType.AVOID, name = "AVOID1")
    }

    private fun area(id: String, corners: List<LatLon>) {
        events += Event.AreaOutlined(id, OutlineMethod.DRAWN, corners)
    }

    private fun suggest(id: String, source: SuggestionSource, evidence: String, text: String = "", tag: LandTag? = null) {
        events += Event.Suggested(id, source, text, tag, 0.9f, listOf(evidence), "test")
    }

    private fun decide(id: String, verdict: Verdict, text: String? = null, tag: LandTag? = null) {
        events += Event.Decided(id, verdict, text, tag)
    }

    private fun record(flags: List<Event.Suggested>) { events += flags }

    private fun thinPatch(vararg names: String) = names.forEachIndexed { i, n -> photo(n, at(i), LandTag.THIN_GRASS) }

    private fun kinds(flags: List<Event.Suggested>) = flags.map { it.id.substringBefore(':') }

    @Test fun threeThinAndOneWetGiveOneFlag() {
        thinPatch("a", "b", "c")
        photo("d", at(1, 1), LandTag.STANDING_WATER)
        val flags = findFlags(state())
        assertEquals(listOf("flag-${FlagKind.WET_THIN.key}"), kinds(flags))
        assertEquals(listOf("a", "b", "c", "d"), flags.single().evidence)
        assertEquals(SuggestionSource.FLAG, flags.single().source)
    }

    @Test fun threeThinWithoutWetGiveASpreadFlag() {
        thinPatch("a", "b", "c")
        assertEquals(listOf("flag-${FlagKind.THIN_SPREAD.key}"), kinds(findFlags(state())))
    }

    @Test fun twoThinAndWetGiveNothing() {
        thinPatch("a", "b")
        photo("d", at(1), LandTag.STANDING_WATER)
        assertTrue(findFlags(state()).isEmpty())
    }

    @Test fun sightingsFurtherThan40mApartDoNotCluster() {
        photo("a", at(0), LandTag.BARE_SOIL)
        photo("b", at(5), LandTag.BARE_SOIL)
        photo("c", at(10), LandTag.BARE_SOIL)
        assertTrue(findFlags(state()).isEmpty())
    }

    @Test fun threePhotosOnOneSpotAreOnePlace() {
        repeat(3) { photo("p$it", at(0), LandTag.THIN_GRASS) }
        assertTrue(findFlags(state()).isEmpty())
    }

    @Test fun poorAccuracyAndMissingPositionAreNotEvidence() {
        photo("a", at(0), LandTag.THIN_GRASS)
        photo("b", at(1, accuracy = 30f), LandTag.THIN_GRASS)
        photo("c", null, LandTag.THIN_GRASS)
        photo("d", at(2, accuracy = 25f), LandTag.THIN_GRASS)
        assertTrue(findFlags(state()).isEmpty())
    }

    @Test fun accuracyOfExactly25mCounts() {
        photo("a", at(0), LandTag.THIN_GRASS)
        photo("b", at(1), LandTag.THIN_GRASS)
        photo("c", at(2, accuracy = 25f), LandTag.THIN_GRASS)
        assertEquals(1, findFlags(state()).size)
    }

    @Test fun erosionNearStandingWaterGivesAFlag() {
        photo("e", at(0), LandTag.EROSION)
        photo("w", at(2), note = "Standing water after the rain")
        val flags = findFlags(state())
        assertEquals(listOf("flag-${FlagKind.EROSION_WATER.key}"), kinds(flags))
        assertEquals(listOf("e", "w"), flags.single().evidence)
    }

    @Test fun erosionAloneGivesNothing() {
        photo("e", at(0), LandTag.EROSION)
        photo("w", at(10), LandTag.STANDING_WATER)
        assertTrue(findFlags(state()).isEmpty())
    }

    @Test fun keywordsMatchWholeWordsOnly() {
        assertEquals(setOf(Sign.THIN), signsInText("Grass is very thin and patchy"))
        assertEquals(setOf(Sign.EROSION), signsInText("A deep GULLY by the road"))
        assertEquals(setOf(Sign.WET, Sign.STANDING_WATER), signsInText("there is a pond"))
        assertEquals(emptySet<Sign>(), signsInText("Thinking about the barely visible wetland marker"))
    }

    @Test fun notesCountAsEvidence() {
        photo("a", at(0), note = "bare ground")
        photo("b", at(1), note = "patchy")
        photo("c", at(2), note = "sparse grass")
        photo("d", at(1, 1), note = "muddy")
        assertEquals(listOf("flag-${FlagKind.WET_THIN.key}"), kinds(findFlags(state())))
    }

    @Test fun onlyAcceptedOrCorrectedSuggestionsCount() {
        photo("a", at(0))
        photo("b", at(1))
        photo("c", at(2))
        suggest("s1", SuggestionSource.PHOTO_TAG, "a", tag = LandTag.THIN_GRASS)
        suggest("s2", SuggestionSource.PHOTO_TAG, "b", tag = LandTag.GOOD_GRASS)
        suggest("s3", SuggestionSource.PHOTO_TAG, "c", tag = LandTag.BARE_SOIL)
        assertTrue("undecided suggestions are not evidence", findFlags(state()).isEmpty())
        decide("s1", Verdict.ACCEPTED)
        decide("s2", Verdict.CORRECTED, tag = LandTag.THIN_GRASS)
        decide("s3", Verdict.REJECTED)
        assertTrue("a rejected tag is not evidence", findFlags(state()).isEmpty())
        photo("d", at(3, 0))
        suggest("s4", SuggestionSource.PHOTO_TAG, "d", tag = LandTag.BARE_SOIL)
        decide("s4", Verdict.ACCEPTED)
        assertEquals(listOf("a", "b", "d"), findFlags(state()).single().evidence)
    }

    @Test fun acceptedTranscriptsCountAndCorrectionsWin() {
        thinPatch("a", "b", "c")
        voice("v", at(1, 1))
        suggest("t1", SuggestionSource.TRANSCRIPT, "v", text = "The ground is dry here")
        decide("t1", Verdict.CORRECTED, text = "The ground is boggy here")
        assertEquals(listOf("flag-${FlagKind.WET_THIN.key}"), kinds(findFlags(state())))
    }

    @Test fun rerunningNeverDuplicates() {
        thinPatch("a", "b", "c")
        val first = findFlags(state())
        assertEquals(first, findFlags(state()))
        record(first)
        assertTrue(findFlags(state()).isEmpty())
    }

    @Test fun idsDependOnlyOnTheEvidence() {
        thinPatch("a", "b", "c")
        val forward = findFlags(state()).single().id
        events.clear()
        listOf("c", "a", "b").forEach { n -> photo(n, at("abc".indexOf(n)), LandTag.THIN_GRASS) }
        assertEquals(forward, findFlags(state()).single().id)
    }

    @Test fun aDecidedFlagIsNotRaisedAgainEvenWhenItsAreaGrows() {
        thinPatch("a", "b", "c")
        val flag = findFlags(state()).single()
        record(listOf(flag))
        decide(flag.id, Verdict.REJECTED)
        photo("d", at(1, 1), LandTag.THIN_GRASS)
        assertTrue(findFlags(state()).isEmpty())
    }

    @Test fun wetSignAfterASpreadFlagGivesTheWetFlag() {
        thinPatch("a", "b", "c")
        record(findFlags(state()))
        photo("w", at(1, 1), LandTag.STANDING_WATER)
        assertEquals(listOf("flag-${FlagKind.WET_THIN.key}"), kinds(findFlags(state())))
    }

    @Test fun aNewPatchSharingOnlyTheWetSightingIsStillFlagged() {
        photo("w", at(0), LandTag.STANDING_WATER)
        val spots = listOf(0 to 2, 1 to 3, -1 to 3)
        listOf("a", "b", "c").forEachIndexed { i, n -> photo(n, at(spots[i].first, spots[i].second), LandTag.THIN_GRASS) }
        val first = findFlags(state())
        record(first)
        decide(first.single().id, Verdict.REJECTED)
        listOf("x", "y", "z").forEachIndexed { i, n -> photo(n, at(spots[i].first, -spots[i].second), LandTag.BARE_SOIL) }
        val second = findFlags(state()).single()
        assertEquals(listOf("w", "x", "y", "z"), second.evidence)
    }

    @Test fun twoSeparatePatchesGiveTwoFlags() {
        thinPatch("a", "b", "c")
        listOf("x", "y", "z").forEachIndexed { i, n -> photo(n, at(100 + i), LandTag.BARE_SOIL) }
        assertEquals(2, findFlags(state()).size)
    }

    private val square = listOf(LatLon(0.5, 0.7), LatLon(0.501, 0.7), LatLon(0.501, 0.701), LatLon(0.5, 0.701))

    @Test fun avoidInsideAAreaIsFlagged() {
        area("p1", square)
        avoid("m", Position(0.5005, 0.7005, 3f))
        val flag = findFlags(state()).single()
        assertTrue(flag.text.startsWith("This area includes an AVOID marker"))
        assertEquals(listOf("m"), flag.evidence)
    }

    @Test fun avoidJustOutsideWithin50mIsFlagged() {
        area("p1", square)
        avoid("m", Position(0.5005, 0.7014, 3f))
        assertEquals(1, findFlags(state()).size)
    }

    @Test fun avoidFarOutsideIsNotFlagged() {
        area("p1", square)
        avoid("m", Position(0.5005, 0.702, 3f))
        assertTrue(findFlags(state()).isEmpty())
    }

    @Test fun oneAvoidNearTwoAreasFlagsBoth() {
        area("p1", square)
        avoid("m", Position(0.5005, 0.7005, 3f))
        record(findFlags(state()))
        area("p2", square.map { LatLon(it.lat, it.lon + 0.0006) })
        assertEquals(1, findFlags(state()).size)
    }

    @Test fun polygonHelpers() {
        assertTrue(inside(square, LatLon(0.5005, 0.7005)))
        assertFalse(inside(square, LatLon(0.502, 0.7005)))
        assertFalse(touches(square.take(2), LatLon(0.5005, 0.7005)))
    }

    @Test fun wordingNeverDiagnosesOrReassures() {
        thinPatch("a", "b", "c")
        photo("w", at(1, 1), LandTag.STANDING_WATER)
        photo("e", at(50), LandTag.EROSION)
        photo("f", at(51), LandTag.STANDING_WATER)
        area("p1", square)
        avoid("m", Position(0.5005, 0.7005, 3f))
        val flags = findFlags(state())
        assertEquals(3, flags.size)
        val banned = listOf("safe", "disease", "infect", "poison", "toxic", "acid", "nutrient", "deficien", "—")
        flags.forEach { f ->
            assertTrue(f.text, f.text.contains("check"))
            banned.forEach { word -> assertFalse("${f.text} says $word", f.text.lowercase().contains(word)) }
        }
    }
}
