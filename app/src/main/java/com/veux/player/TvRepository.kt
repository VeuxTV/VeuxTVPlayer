package com.veux.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class TvRepository(cacheDir: File) {
    private val cacheFile = File(cacheDir, "veuxplayer_playlist.m3u")

    suspend fun loadPlaylist(
        playlistUrl: String,
        requestHeaders: Map<String, String> = emptyMap()
    ): Result<LoadedPlaylist> = withContext(Dispatchers.IO) {
        try {
            val connection = (URL(playlistUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                requestHeaders.forEach { (k, v) ->
                    if (v.isNotBlank()) setRequestProperty(k, v)
                }
            }
            val text = try {
                val code = connection.responseCode
                if (code !in 200..299) {
                    throw IOException("HTTP $code")
                }
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
            if (text.contains("#EXTM3U") || text.contains("#EXTINF")) {
                cacheFile.writeText(text)
            }
            Result.success(M3uParser.parseWithHeaders(text))
        } catch (e: Exception) {
            if (cacheFile.exists() && cacheFile.length() > 0L) {
                Result.success(M3uParser.parseWithHeaders(cacheFile.readText()))
            } else {
                Result.failure(e)
            }
        }
    }
}
