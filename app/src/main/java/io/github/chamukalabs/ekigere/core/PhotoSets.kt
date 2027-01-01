package io.github.chamukalabs.ekigere.core

/** Below this share two photos may not join in a 3D model. */
const val WEAK_OVERLAP = 0.4f

/** Above this the two photos are nearly the same view and add no depth. */
const val SAME_VIEW = 0.9f

/** The compass circle in parts. A model needs the subject seen from most of them. */
const val SIDES = 8
private const val FULL_CIRCLE = 360f

/** [weakLinks] includes photos whose join was never measured. */
data class SetReview(val photos: Int, val weakLinks: Int, val sides: Int)

fun LandState.photosIn(setId: String): List<Observation> = observations.values.filter { it.photoSetId == setId }.sortedBy { it.atMs }

fun LandState.reviewOf(setId: String): SetReview {
    val photos = photosIn(setId)
    return SetReview(photos.size, photos.drop(1).count { (it.overlap ?: 0f) < WEAK_OVERLAP }, sidesSeen(photos.filter { it.headingIsGood }.mapNotNull { it.headingDeg }))
}

fun sidesSeen(headings: List<Float>): Int =
    headings.map { (((it / FULL_CIRCLE * SIDES) + 0.5f).toInt()) % SIDES }.distinct().size

/** What to do next, in one line. [share] is null before the first photo. */
fun setAdvice(share: Float?): String = when {
    share == null -> "Take the first photo. Get the whole side in."
    share == 0f -> "This view does not join the last photo. Point back at it."
    share < WEAK_OVERLAP -> "Too far from the last photo. Step back toward it."
    share > SAME_VIEW -> "Same view. Take a step sideways."
    else -> "Good. Take it now."
}
