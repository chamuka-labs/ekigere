package io.github.chamukalabs.ekigere.data

import android.content.Context
import io.github.chamukalabs.ekigere.core.Zone
import java.util.UUID

private const val FILE = "settings"
private const val ZONE = "zone"
private const val TEST_BUILDS = "test_builds"
private const val SOURCE_KEY = "source_key"
private const val MEASURED_BY = "measured_by"
private const val SOURCE_KEY_CHARS = 12

/** The few choices that are not records. */
class Settings(context: Context) {
    private val store = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    init {
        Zone.choose(store.getString(ZONE, null))
    }

    /** A time zone name such as Africa/Nairobi, or null for the device's own. Returns false for a name nobody knows. */
    fun chooseZone(name: String?): Boolean {
        if (!Zone.choose(name)) return false
        store.edit().putString(ZONE, name).apply()
        return true
    }

    /** Whether updates may also be builds nobody has tried in the field. */
    var testBuilds: Boolean
        get() = store.getBoolean(TEST_BUILDS, false)
        set(value) = store.edit().putBoolean(TEST_BUILDS, value).apply()

    /** The name last written beside a measurement, so it is typed once. */
    var measuredBy: String
        get() = store.getString(MEASURED_BY, null).orEmpty()
        set(value) = store.edit().putString(MEASURED_BY, value).apply()

    /** A random name for this installation in exports, so two devices' records are never taken for one. */
    val sourceKey: String
        @Synchronized get() = store.getString(SOURCE_KEY, null) ?: UUID.randomUUID().toString().replace("-", "").take(SOURCE_KEY_CHARS).also {
            store.edit().putString(SOURCE_KEY, it).commit()
        }

    /** A device restored from an export carries on as the same source, or Ekifo would keep both copies of every record. */
    fun takeOverSourceKey(key: String) {
        store.edit().putString(SOURCE_KEY, key).commit()
    }
}
