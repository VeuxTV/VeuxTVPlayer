package com.veuxplayer.app

import com.veuxplayer.app.IptvPlaylistLoader
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class IptvChannel(
    val id: String,
    val number: Int,
    val name: String,
    val group: String,
    val logoUrl: String?,
    val tvgId: String?,
    val streamUrl: String,
    val headers: Map<String, String> = emptyMap()
)

class IptvPlaylistLoader(private val context: Context) {

    private val cacheFile: File
        get() = File(context.cacheDir, "playlist_cache.m3u")

    suspend fun loadFromUrl(url: String, useCacheOnError: Boolean = true): List<IptvChannel> =
        withContext(Dispatchers.IO) {
            val rawText = try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "VeuxPlayer/1.0 (Android)")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                if (body.contains("#EXTM3U") || body.contains("#EXTINF")) {
                    cacheFile.writeText(body)
                }
                body
            } catch (e: Exception) {
                if (useCacheOnError && cacheFile.exists()) cacheFile.readText() else throw e
            }

            parseM3u(rawText)
        }

    fun parseM3u(content: String): List<IptvChannel> {
        val lines = content.lines()
        val channels = mutableListOf<IptvChannel>()

        var pendingExtInf: String? = null
        val pendingHeaders = mutableMapOf<String, String>()
        var number = 1

        for (raw in lines) {
            val line = raw.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTINF:") -> {
                    pendingExtInf = line
                }
                line.startsWith("#EXTVLCOPT:http-user-agent=") -> {
                    pendingHeaders["User-Agent"] = line.removePrefix("#EXTVLCOPT:http-user-agent=").trim()
                }
                line.startsWith("#EXTVLCOPT:http-referrer=") -> {
                    pendingHeaders["Referer"] = line.removePrefix("#EXTVLCOPT:http-referrer=").trim()
                }
                line.startsWith("#") -> Unit
                else -> {
                    val extInf = pendingExtInf.orEmpty()
                    val streamPart = line.substringBefore("|")
                    val pipeHeaders = if ("|" in line) {
                        line.substringAfter("|").split("&").mapNotNull { pair ->
                            val idx = pair.indexOf('=')
                            if (idx > 0) pair.substring(0, idx).trim() to pair.substring(idx + 1).trim() else null
                        }.toMap()
                    } else {
                        emptyMap()
                    }

                    val name = extInf.substringAfterLast(",", "Канал $number").trim().ifBlank { "Канал $number" }
                    val group = extractAttr(extInf, "group-title") ?: "Все каналы"
                    val logo = extractAttr(extInf, "tvg-logo")?.takeIf { it.isNotBlank() }
                    val tvgId = extractAttr(extInf, "tvg-id")?.takeIf { it.isNotBlank() }

                    channels += IptvChannel(
                        id = "ch_${number}_${name.hashCode()}",
                        number = number,
                        name = name,
                        group = group,
                        logoUrl = logo,
                        tvgId = tvgId,
                        streamUrl = streamPart,
                        headers = pendingHeaders + pipeHeaders
                    )
                    number++
                    pendingExtInf = null
                    pendingHeaders.clear()
                }
            }
        }
        return channels
    }

    private fun extractAttr(extInf: String, attr: String): String? {
        val regex = Regex("""$attr="([^"]*)"""")
        return regex.find(extInf)?.groupValues?.getOrNull(1)
    }
}
