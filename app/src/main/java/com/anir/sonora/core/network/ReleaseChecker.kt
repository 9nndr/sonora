package dev.sonora.player.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

object ReleaseChecker {
    private val json = Json { ignoreUnknownKeys = true }
    private val numericTag = Regex("""(?:build-|v?)(\d+)""")

    @Serializable
    private data class GitHubRelease(val tag_name: String, val html_url: String? = null)

    data class UpdateStatus(val hasUpdate: Boolean, val latestTag: String, val releaseUrl: String)

    fun check(client: OkHttpClient, repository: String, currentBuild: Int): UpdateStatus {
        if (repository.isBlank() || !repository.contains("/")) {
            throw IOException("Repository not configured for this build")
        }
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repository/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        val call = client.newCall(req)
        call.timeout().timeout(8, TimeUnit.SECONDS)
        return call.execute().use { res ->
            if (!res.isSuccessful) throw IOException("GitHub API returned ${res.code}")
            val body = res.body?.string() ?: throw IOException("Empty release response")
            evaluate(body, currentBuild, "https://github.com/$repository/releases/latest")
        }
    }

    internal fun evaluate(jsonBody: String, currentBuild: Int, fallbackUrl: String): UpdateStatus {
        val release = json.decodeFromString<GitHubRelease>(jsonBody)
        val parsed = numericTag.find(release.tag_name)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw IOException("Unrecognized release tag: ${release.tag_name}")
        return UpdateStatus(
            hasUpdate = parsed > currentBuild,
            latestTag = release.tag_name,
            releaseUrl = release.html_url ?: fallbackUrl,
        )
    }
}
