package io.github.chamukalabs.ekigere.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import io.github.chamukalabs.ekigere.core.Event
import io.github.chamukalabs.ekigere.core.LandState
import io.github.chamukalabs.ekigere.core.Position
import io.github.chamukalabs.ekigere.core.Recorded
import io.github.chamukalabs.ekigere.core.TrackPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

private const val DB_NAME = "ekigere.db"
private const val DB_VERSION = 1

/**
 * The only way in or out of storage. Rows are added and never changed: the database itself refuses UPDATE and DELETE.
 * Every write is on disk before the call returns.
 */
class Store(context: Context) {
    private val helper = Helper(context)
    private val json = Json { ignoreUnknownKeys = true }

    /** Original photos and audio, named by observation id. */
    val mediaDir = File(context.filesDir, "media").apply { mkdirs() }

    private val _state = MutableStateFlow(LandState.of(events()))
    val state: StateFlow<LandState> = _state

    fun mediaFile(name: String) = File(mediaDir, name)

    @Synchronized
    fun record(event: Event, atMs: Long = System.currentTimeMillis()): Recorded {
        val values = ContentValues().apply {
            put("at_ms", atMs)
            put("payload", json.encodeToString(Event.serializer(), event))
        }
        val recorded = Recorded(helper.writableDatabase.insertOrThrow("event", null, values), atMs, event)
        _state.value = _state.value.apply(recorded)
        return recorded
    }

    fun events(): List<Recorded> =
        helper.readableDatabase.rawQuery("SELECT seq, at_ms, payload FROM event ORDER BY seq", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Recorded(c.getLong(0), c.getLong(1), json.decodeFromString(Event.serializer(), c.getString(2))))
                }
            }
        }

    @Synchronized
    fun addTrackPoint(point: TrackPoint) {
        val values = ContentValues().apply {
            put("walk_id", point.walkId)
            put("time_ms", point.timeMs)
            put("lat", point.position.lat)
            put("lon", point.position.lon)
            put("accuracy_m", point.position.accuracyM)
            put("altitude_m", point.position.altitudeM)
            put("age_ms", point.position.ageMs)
            put("speed_mps", point.speedMps)
        }
        helper.writableDatabase.insertOrThrow("track_point", null, values)
    }

    fun track(walkId: String): List<TrackPoint> = helper.readableDatabase.rawQuery(
        "SELECT time_ms, lat, lon, accuracy_m, altitude_m, age_ms, speed_mps FROM track_point WHERE walk_id = ? ORDER BY seq",
        arrayOf(walkId),
    ).use { c ->
        buildList {
            while (c.moveToNext()) {
                val altitude = if (c.isNull(4)) null else c.getDouble(4)
                val speed = if (c.isNull(6)) null else c.getFloat(6)
                val position = Position(c.getDouble(1), c.getDouble(2), c.getFloat(3), altitude, c.getLong(5))
                add(TrackPoint(walkId, position, c.getLong(0), speed))
            }
        }
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
    }

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.enableWriteAheadLogging()
            // FULL, not the WAL default of NORMAL: a flat battery must not take back the last points.
            db.execSQL("PRAGMA synchronous=FULL")
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE event (seq INTEGER PRIMARY KEY AUTOINCREMENT, at_ms INTEGER NOT NULL, payload TEXT NOT NULL)")
            db.execSQL(
                "CREATE TABLE track_point (seq INTEGER PRIMARY KEY AUTOINCREMENT, walk_id TEXT NOT NULL, time_ms INTEGER NOT NULL, " +
                    "lat REAL NOT NULL, lon REAL NOT NULL, accuracy_m REAL NOT NULL, altitude_m REAL, age_ms INTEGER NOT NULL, speed_mps REAL)",
            )
            db.execSQL("CREATE INDEX track_point_walk ON track_point(walk_id, seq)")
            for (table in listOf("event", "track_point")) {
                for (change in listOf("UPDATE", "DELETE")) {
                    db.execSQL(
                        "CREATE TRIGGER ${table}_no_$change BEFORE $change ON $table " +
                            "BEGIN SELECT RAISE(ABORT, 'ekigere records are never changed'); END",
                    )
                }
            }
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
            error("No migration from $oldVersion to $newVersion")
    }
}
