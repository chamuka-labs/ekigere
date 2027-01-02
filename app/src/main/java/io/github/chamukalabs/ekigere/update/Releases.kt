package io.github.chamukalabs.ekigere.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private const val APK = "ekigere.apk"
private const val UPLOADED = "uploaded"
private val TAG = Regex("""v(\d+\.\d+\.\d+-main\.(\d{1,7}))""")
private val SHA256 = Regex("sha256:([0-9a-f]{64})")

/** The same number as CODE_OFFSET in release.yml, which builds the version code from the run number. */
private const val CODE_OFFSET = 100

/** One published build that can be downloaded. */
data class Build(val version: String, val code: Int, val test: Boolean, val bytes: Long, val sha256: String, val url: String)

@Serializable
private data class Release(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<Asset> = emptyList(),
)

@Serializable
private data class Asset(
    val name: String,
    val state: String = "",
    val size: Long = 0,
    val digest: String? = null,
    @SerialName("browser_download_url") val url: String = "",
)

/** Reads GitHub's answer about releases. A release without a usable APK is skipped, not an error. */
object Releases {
    private val json = Json { ignoreUnknownKeys = true }

    fun one(text: String): List<Build> = listOfNotNull(buildOf(json.decodeFromString<Release>(text)))

    fun list(text: String): List<Build> = json.decodeFromString<List<Release>>(text).mapNotNull(::buildOf)

    /** The newest build above the installed one. The list's own order says nothing: an old build can be promoted later. */
    fun newer(builds: List<Build>, installedCode: Long, testBuilds: Boolean): Build? =
        builds.filter { (testBuilds || !it.test) && it.code > installedCode }.maxByOrNull { it.code }

    private fun buildOf(release: Release): Build? {
        if (release.draft) return null
        val (version, run) = TAG.matchEntire(release.tag)?.destructured ?: return null
        val apk = release.assets.firstOrNull { it.name == APK && it.state == UPLOADED && it.size > 0 } ?: return null
        val sha256 = apk.digest?.let(SHA256::matchEntire)?.groupValues?.get(1) ?: return null
        return Build(version, CODE_OFFSET + run.toInt(), release.prerelease, apk.size, sha256, apk.url)
    }
}
