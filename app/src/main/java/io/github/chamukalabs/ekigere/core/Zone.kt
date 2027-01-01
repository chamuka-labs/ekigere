package io.github.chamukalabs.ekigere.core

import java.time.ZoneId

/** The time zone every screen and export shows. The device's own, unless the owner picked another: a tablet is often set wrong. */
object Zone {
    @Volatile
    private var chosen: ZoneId? = null

    val current: ZoneId get() = chosen ?: ZoneId.systemDefault()
    val id: String get() = current.id

    /** Null goes back to the device's zone. An unknown name changes nothing and returns false. */
    fun choose(name: String?): Boolean {
        if (name == null) {
            chosen = null
            return true
        }
        chosen = runCatching { ZoneId.of(name) }.getOrElse { return false }
        return true
    }
}
