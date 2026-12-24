package com.veux.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
                requestMethod = "GET"
                requestHeaders.forEach { (k, v) ->
                    if (v.isNotBlank()) setRequestProperty(k, v)
                }
            }
            val text = try {
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
            cacheFile.writeText(text)
            Result.success(M3uParser.parseWithHeaders(text))
        } catch (e: Exception) {
            if (cacheFile.exists()) {
                Result.success(M3uParser.parseWithHeaders(cacheFile.readText()))
            } else {
                Result.failure(e)
            }
        }
    }
}
```[cite: 15]
