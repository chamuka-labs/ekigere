package io.github.chamukalabs.ekigere.update

import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private val sha = "a".repeat(64)

    private fun release(tag: String, pre: Boolean = true, draft: Boolean = false, asset: String = "ekigere.apk", state: String = "uploaded", digest: String? = "sha256:$sha") =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$pre,"new_field":[1],"assets":[
            {"name":"ekigere.apk.sha256","state":"uploaded","size":78,"digest":"sha256:${"b".repeat(64)}","browser_download_url":"https://github.com/s"},
            {"name":"$asset","state":"$state","size":111,"digest":${digest?.let { "\"$it\"" }},"browser_download_url":"https://github.com/a"}]}"""

    private fun list(vararg releases: String) = Releases.list(releases.joinToString(",", "[", "]"))

    @Test
    fun readsABuild() {
        assertEquals(listOf(Build("0.2.0-main.2", 102, true, 111, sha, "https://github.com/a")), list(release("v0.2.0-main.2")))
    }

    @Test
    fun skipsWhatCannotBeInstalled() {
        val bad = list(
            release("v0.2.0-main.9", draft = true), release("v0.2.0"), release("nightly"), release("v0.2.0-main.9", asset = "other.apk"),
            release("v0.2.0-main.9", state = "starter"), release("v0.2.0-main.9", digest = null), release("v0.2.0-main.9", digest = "md5:1"),
        )
        assertEquals(emptyList<Build>(), bad)
    }

    @Test
    fun takesTheHighestBuildWhateverTheOrder() {
        val builds = list(release("v0.2.0-main.9"), release("v0.2.0-main.10"), release("v0.2.0-main.2"))
        assertEquals(110, Releases.newer(builds, 102, testBuilds = true)?.code)
    }

    @Test
    fun neverGoesBack() {
        val builds = list(release("v0.2.0-main.2", pre = false), release("v0.2.0-main.3", pre = false))
        assertNull(Releases.newer(builds, 103, testBuilds = true))
        assertNull(Releases.newer(builds, 120, testBuilds = false))
    }

    @Test
    fun testBuildsOnlyWhenAskedFor() {
        val builds = list(release("v0.2.0-main.8"), release("v0.2.0-main.5", pre = false))
        assertEquals(105, Releases.newer(builds, 102, testBuilds = false)?.code)
        assertEquals(108, Releases.newer(builds, 102, testBuilds = true)?.code)
    }

    @Test
    fun trustsOnlyGitHubOverHttps() {
        listOf("https://github.com/a", "https://api.github.com/a", "https://release-assets.githubusercontent.com/a").forEach { assertTrue(it, GitHub.trusted(URL(it))) }
        listOf("http://github.com/a", "https://github.com.example.org/a", "https://evilgithub.com/a", "https://evilgithubusercontent.com/a", "https://github.com@example.org/a")
            .forEach { assertFalse(it, GitHub.trusted(URL(it))) }
    }
}
