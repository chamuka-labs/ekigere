package io.github.chamukalabs.ekigere.core

private const val ENOUGH_PHOTOS = 8
private const val ENOUGH_MEASUREMENTS = 3
private const val SET_MIN_PHOTOS = 20

/** One thing worth recording. [found] ticks it from the records; without it the owner ticks it. */
class CheckItem(val key: String, val label: String, val found: ((LandState, Area) -> Boolean)? = null)

/** What to record before a project can be planned from the desk. */
object Checklist {
    private val photos = CheckItem("photos", "$ENOUGH_PHOTOS photos or more, from every side") { state, area ->
        state.observationsIn(area.id).count { it.kind == ObservationKind.PHOTO } >= ENOUGH_PHOTOS
    }
    private val measured = CheckItem("measured", "$ENOUGH_MEASUREMENTS lengths measured with a tape or laser") { state, area ->
        state.measurementsOf(area.id).count { it.method == MeasureMethod.TAPE || it.method == MeasureMethod.LASER } >= ENOUGH_MEASUREMENTS
    }
    private val note = CheckItem("note", "A note on what it is for and what is wrong today") { state, area ->
        area.note.isNotBlank() || state.observationsIn(area.id).any { it.kind == ObservationKind.VOICE }
    }
    private val model = CheckItem("model", "A 3D photo set of $SET_MIN_PHOTOS photos or more") { state, area ->
        state.photoSets.values.filter { it.areaId == area.id }.any { set ->
            state.observations.values.count { it.photoSetId == set.id } >= SET_MIN_PHOTOS
        }
    }
    private val common = listOf(photos, measured, note, model)

    fun of(kind: ProjectKind?): List<CheckItem> = common + when (kind) {
        ProjectKind.FARM -> listOf(
            CheckItem("farm_gates", "Gates and water marked"),
            CheckItem("farm_slope", "Which way rain water runs, and where it stands"),
            CheckItem("farm_animals", "How many animals use it, and when"),
        )
        ProjectKind.BUILDING -> listOf(
            CheckItem("building_posts", "Post spacing, wall heights and roof height"),
            CheckItem("building_ground", "Ground at each corner, photographed"),
            CheckItem("building_access", "How a truck gets there, and where power and water come from"),
            CheckItem("building_condition", "Damage photographed close up"),
        )
        ProjectKind.HOME -> listOf(
            CheckItem("home_rooms", "Each room's length, width and height"),
            CheckItem("home_openings", "Doors and windows measured"),
            CheckItem("home_services", "Sockets, pipes and drains photographed"),
        )
        ProjectKind.GARDEN -> listOf(
            CheckItem("garden_sun", "Where shade falls in the morning and afternoon"),
            CheckItem("garden_water", "Nearest water, and how far it is"),
            CheckItem("garden_soil", "Soil photographed close up"),
        )
        ProjectKind.OTHER, null -> emptyList()
    }

    fun done(item: CheckItem, state: LandState, area: Area): Boolean = item.found?.invoke(state, area) ?: (item.key in area.checked)
}
