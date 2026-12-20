package com.veuxtv.plus

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class TvRepository(private val cacheDir: File) {
    private val cacheFile = File(cacheDir, "veuxtv_playlist.m3u")

    suspend fun loadPlaylist(playlistUrl: String): Result<List<TvChannel>> = withContext(Dispatchers.IO) {
        try {
            val connection = (URL(playlistUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 12000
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
