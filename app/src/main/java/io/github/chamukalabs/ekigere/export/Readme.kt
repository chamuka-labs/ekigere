package io.github.chamukalabs.ekigere.export

import io.github.chamukalabs.ekigere.core.Zone
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.ObservationKind
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.Verdict

/** Numbers that only the export run knows. */
data class RunFacts(val trackPoints: Int, val mediaCopied: Int, val mediaMissing: Int, val mediaWithheld: Int = 0)

object ReadmeWriter {
    fun write(out: Appendable, state: LandState, events: List<Recorded>, facts: RunFacts, appVersion: String, nowMs: Long) {
        val observations = state.observations.values
        val unplaced = observations.count { it.position == null }
        val suggestions = state.suggestions.values
        val tooSmall = state.areas.values.count { closedRing(it.current.outline) == null }
        val lines = listOf(
            "Ekigere export",
            "Made ${Fmt.local(nowMs)} (${Zone.id}) by Ekigere $appVersion.",
            "",
            "Read this first",
            "Positions are from the phone's GPS, in WGS84 latitude and longitude. This is reconnaissance only.",
            "It is not a survey and it is not a legal boundary. Check anything that matters on the ground.",
            "Times in the map files and events.jsonl are UTC. The two CSV files also show ${Zone.id} time.",
            "",
            "Counts",
            "Walks: ${state.walks.size}",
            "Track points: ${facts.trackPoints}",
            "Photos: ${observations.count { it.kind == ObservationKind.PHOTO }}",
            "Voice notes: ${observations.count { it.kind == ObservationKind.VOICE }}",
            "Markers: ${observations.count { it.kind == ObservationKind.MARKER }}",
            "Items without a position: $unplaced (in observations.csv and events.jsonl, not on the maps)",
            "Items removed by the user: ${events.count { it.event is Event.ObservationRemoved }} (only in events.jsonl)",
            "Areas: ${state.areas.size}, with ${state.areas.values.sumOf { it.versions.size }} outline versions",
            "Areas with fewer than 3 corners, not drawn on the maps: $tooSmall",
            "Suggestions not yet accepted: ${suggestions.count { it.decision == null }}",
            "Suggestions accepted or corrected: ${suggestions.count { it.decision != null && it.decision.verdict != Verdict.REJECTED }}",
            "Suggestions rejected: ${suggestions.count { it.decision?.verdict == Verdict.REJECTED }} (only in events.jsonl)",
            "Events: ${events.size}",
            "Media files copied: ${facts.mediaCopied}",
            "Media files missing on the phone: ${facts.mediaMissing} (marked missing in media/manifest.csv)",
            "Media files left out on purpose: ${facts.mediaWithheld} (marked withheld in media/manifest.csv)",
            "",
            "Files",
            "walks.gpx: tracks and markers. A new track piece starts where fixes are more than 30 seconds apart.",
            "land.geojson: tracks, located items, current area outlines and located suggestions.",
            "area-versions.geojson: every version of every area outline.",
            "land.kml: the same for Google Earth, in folders.",
            "observations.csv and track.csv: spreadsheets. Text starting with = + - or @ has a leading quote.",
            "measurements.csv: lengths measured on the ground. photo-sets.csv: 3D photo sets; observations.csv says which photo is in which.",
            "ekifo.ndjson: one batch for Ekifo. Import it with: ekifo ingest --source <its source_id> ekifo.ndjson",
            "It carries voice note words and photo tags only where you accepted or corrected them.",
            "An area marked Planned goes in as a plan, so Ekifo does not count it as something that exists.",
            "Ekifo answers smaller_snapshot_needs_review when something was removed or cleared since the last import.",
            "Check that you meant it, then run the same command with --allow-smaller.",
            "It answers stale_snapshot when this export is older than what it holds. Import a newer export instead.",
            "An item's area is worked out from its position and direction unless the owner chose it. area_reason says which.",
            "events.jsonl: every stored event, the full record.",
            "media/: original photos and audio, byte for byte. manifest.csv lists size and SHA-256 of each.",
            "export.json: size and SHA-256 of every other file. It is written last, so a copy without it is not whole.",
            "To check a copy on a computer: python3 tools/verify/check_export.py <this folder>, from the Ekigere source.",
            "To bring it back: on a device with no records, open Export, then Check or restore an export.",
            "Map files draw a track piece only when it has two or more points. Every point is in track.csv.",
            "Suggestions that were not accepted are labelled \"$UNCONFIRMED_LABEL\".",
        )
        out.append(lines.joinToString("\n")).append('\n')
    }
}
