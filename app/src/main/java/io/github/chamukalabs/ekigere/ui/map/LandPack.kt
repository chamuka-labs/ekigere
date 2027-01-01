package io.github.chamukalabs.ekigere.ui.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.chamukalabs.ekigere.core.LatLon
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.io.File

/** Larger images are read at a lower resolution: GPU textures stop at about this size. */
private const val MAX_IMAGE_SIDE_PX = 4096

data class PackImage(val id: String, val label: String, val file: File, val corners: List<LatLon>, val date: String, val credit: String)

data class RefPoint(val name: String, val at: LatLon)

data class LandPack(
    val name: String,
    val center: LatLon?,
    val images: List<PackImage>,
    val outline: List<List<LatLon>>,
    val outlineLabel: String,
    val points: List<RefPoint>,
) {
    val extent: List<LatLon> get() = images.flatMap { it.corners } + outline.flatten() + points.map { it.at } + listOfNotNull(center)
}

/** Reads the land pack, keeping every part that makes sense and skipping the rest. Null when there is none. */
object LandPackReader {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun read(dir: File?): LandPack? {
        val file = dir?.let { File(it, "landpack.json") } ?: return null
        val root = runCatching { json.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull() ?: return null
        val outlineObject = root["outline"] as? JsonObject
        return LandPack(
            name = root.string("name") ?: "Land",
            center = lonLat(root["center"]),
            images = (root["images"] as? JsonArray).orEmpty().mapNotNull { image(dir, it) },
            outline = outlineObject?.string("file")?.let { lines(readJson(File(dir, it))) }.orEmpty(),
            outlineLabel = outlineObject?.string("label") ?: "Traced outline, not a survey",
            points = root.string("points")?.let { points(readJson(File(dir, it))) }.orEmpty(),
        )
    }

    private fun image(dir: File, element: JsonElement): PackImage? {
        val o = element as? JsonObject ?: return null
        val file = o.string("file")?.let { File(dir, it) }?.takeIf { it.isFile } ?: return null
        val corners = (o["corners"] as? JsonArray).orEmpty().mapNotNull(::lonLat)
        if (corners.size != 4) return null
        val id = o.string("id") ?: file.name
        return PackImage(id, o.string("label") ?: id, file, corners, o.string("date").orEmpty(), o.string("credit").orEmpty())
    }

    private fun readJson(file: File): JsonElement? = runCatching { json.parseToJsonElement(file.readText()) }.getOrNull()

    /** Every line or ring in a GeoJSON file, whatever its shape. */
    fun lines(element: JsonElement?): List<List<LatLon>> {
        val o = element as? JsonObject ?: return emptyList()
        val coordinates = o["coordinates"] as? JsonArray
        return when (o.string("type")) {
            "FeatureCollection" -> (o["features"] as? JsonArray).orEmpty().flatMap(::lines)
            "Feature" -> lines(o["geometry"])
            "GeometryCollection" -> (o["geometries"] as? JsonArray).orEmpty().flatMap(::lines)
            "LineString" -> listOfNotNull(line(coordinates))
            "MultiLineString", "Polygon" -> coordinates.orEmpty().mapNotNull(::line)
            "MultiPolygon" -> coordinates.orEmpty().flatMap { (it as? JsonArray).orEmpty().mapNotNull(::line) }
            else -> emptyList()
        }
    }

    fun points(element: JsonElement?): List<RefPoint> {
        val features = ((element as? JsonObject)?.get("features") as? JsonArray).orEmpty()
        return features.mapNotNull { f ->
            val o = f as? JsonObject ?: return@mapNotNull null
            val geometry = o["geometry"] as? JsonObject ?: return@mapNotNull null
            if (geometry.string("type") != "Point") return@mapNotNull null
            val at = lonLat(geometry["coordinates"]) ?: return@mapNotNull null
            RefPoint((o["properties"] as? JsonObject)?.string("name").orEmpty(), at)
        }
    }

    private fun line(element: JsonElement?): List<LatLon>? =
        (element as? JsonArray)?.mapNotNull(::lonLat)?.takeIf { it.size >= 2 }

    private fun lonLat(element: JsonElement?): LatLon? {
        val a = element as? JsonArray ?: return null
        if (a.size < 2) return null
        val lon = (a[0] as? JsonPrimitive)?.doubleOrNull ?: return null
        val lat = (a[1] as? JsonPrimitive)?.doubleOrNull ?: return null
        return LatLon(lat, lon).takeIf(MapGeometry::finite)
    }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Null when the file cannot be decoded, so a broken image only costs that image. */
    fun bitmap(image: PackImage): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_IMAGE_SIDE_PX) sample *= 2
        BitmapFactory.decodeFile(image.file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}
