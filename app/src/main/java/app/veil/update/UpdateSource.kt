package app.veil.update

import app.veil.BuildConfig
import org.json.JSONObject
import java.io.File

internal interface UpdateSource {
    suspend fun latest(): UpdateRelease
    suspend fun download(release: UpdateRelease, target: File, progress: suspend (Long) -> Unit)
}

internal class GitHubUpdateSource : UpdateSource {
    private val http = UpdateHttp()
    override suspend fun latest(): UpdateRelease {
        val repository = BuildConfig.UPDATE_REPOSITORY
        val latest = JSONObject(http.text("https://api.github.com/repos/$repository/releases/latest"))
        require(!latest.getBoolean("draft") && !latest.getBoolean("prerelease"))
        val tag = latest.getString("tag_name")
        require(tag.matches(Regex("v[0-9]+\\.[0-9]+\\.[0-9]+")))
        val assets = latest.getJSONArray("assets")
        val manifest = (0 until assets.length()).map { assets.getJSONObject(it) }.single { it.getString("name") == "update.json" }
        val url = manifest.getString("browser_download_url")
        UpdateRelease.requireAssetUrl(url,repository,tag)
        val release = UpdateRelease.parse(http.text(url),repository,tag,latest.optString("body"))
        require((0 until assets.length()).map { assets.getJSONObject(it) }.any {
            it.getString("browser_download_url") == release.url && it.getLong("size") == release.size
        })
        return release
    }
    override suspend fun download(release: UpdateRelease, target: File, progress: suspend (Long) -> Unit) = http.download(release,target,progress)
}
