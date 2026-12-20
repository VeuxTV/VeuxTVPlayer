package com.veux.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class TvRepository(cacheDir: File) {
    private val cacheFile = File(cacheDir, "veuxplayer_playlist.m3u")

    suspend fun loadPlaylist(playlistUrl: String): Result<List<TvChannel>> = withContext(Dispatchers.IO) {
        try {
            val connection = (URL(playlistUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                requestMethod = "GET"
            }
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()
            cacheFile.writeText(text)
            Result.success(M3uParser.parse(text))
        } catch (e: Exception) {
            if (cacheFile.exists()) {
                Result.success(M3uParser.parse(cacheFile.readText()))
            } else {
                Result.failure(e)
            }
        }
    }
}
