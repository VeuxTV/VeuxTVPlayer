package com.veux.player

data class TvChannel(
    val name: String,
    val url: String,
    val group: String = "Эфир",
    val logo: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val userAgent: String? = null,
    val referer: String? = null
)

data class TvChannelItem(
    val number: Int,
    val name: String,
    val url: String,
    val logo: String? = null,
    val epgTitle: String? = null
)

data class PlaylistEntry(
    val id: String,
    val name: String,
    val url: String,
    val userAgent: String? = null,
    val referer: String? = null
)

data class EpgProgram(
    val channelId: String,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val description: String = ""
)

data class LoadedPlaylist(
    val channels: List<TvChannel>,
    val userAgent: String? = null,
    val referer: String? = null
)

enum class ViewMode { LIST, TILE, GRID }
```[cite: 7]

### 2. `M3uParser.kt`
```kotlin
package com.veux.player

object M3uParser {
    private val groupRegex = Regex("""group-title="([^"]*)"""")
    private val logoRegex = Regex("""tvg-logo="([^"]*)"""")
    private val idRegex = Regex("""tvg-id="([^"]*)"""")
    private val tvgNameRegex = Regex("""tvg-name="([^"]*)"""")
    private val uaRegex = Regex("""(?:http-user-agent|user-agent)=([^\r\n]+)""", RegexOption.IGNORE_CASE)
    private val refRegex = Regex("""(?:http-refer+er|referer)=([^\r\n]+)""", RegexOption.IGNORE_CASE)

    fun parse(content: String): List<TvChannel> = parseWithHeaders(content).channels

    fun parseWithHeaders(content: String): LoadedPlaylist {
        val channels = ArrayList<TvChannel>(128)
        var playlistUa: String? = null
        var playlistRef: String? = null

        var pendingName = ""
        var pendingGroup = "Эфир"
        var pendingLogo: String? = null
        var pendingId: String? = null
        var pendingTvgName: String? = null
        var pendingUa: String? = null
        var pendingRef: String? = null

        var seenFirstChannel = false

        content.lineSequence()
            .map { it.trim() }
            .forEach { line ->
                when {
                    line.startsWith("#EXTM3U", ignoreCase = true) -> {
                        if (playlistUa == null) {
                            playlistUa = uaRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }
                        }
                        if (playlistRef == null) {
                            playlistRef = refRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }
                        }
                    }

                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                        val ua = uaRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }
                        val ref = refRegex.find(line)?.groupValues?.get(1)?.trim()?.trim('"')?.ifBlank { null }
                        if (!seenFirstChannel && ua != null && playlistUa == null) playlistUa = ua
                        if (!seenFirstChannel && ref != null && playlistRef == null) playlistRef = ref
                        if (ua != null) pendingUa = ua
                        if (ref != null) pendingRef = ref
                    }

                    line.startsWith("#EXTINF:", ignoreCase = true) -> {
                        pendingGroup = groupRegex.find(line)?.groupValues?.get(1)?.trim()?.ifBlank { "Эфир" } ?: "Эфир"
                        pendingLogo = logoRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        pendingId = idRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        pendingTvgName = tvgNameRegex.find(line)?.groupValues?.get(1)?.ifBlank { null }
                        val afterComma = line.substringAfterLast(",", "").trim()
                        pendingName = afterComma.ifBlank { pendingTvgName ?: "Канал" }
                    }

                    line.isNotEmpty() && !line.startsWith("#") -> {
                        seenFirstChannel = true
                        channels += TvChannel(
                            name = pendingName.ifBlank { "Канал ${channels.size + 1}" },
                            url = line,
                            group = pendingGroup,
                            logo = pendingLogo,
                            tvgId = pendingId,
                            tvgName = pendingTvgName,
                            userAgent = pendingUa,
                            referer = pendingRef
                        )
                        pendingName = ""
                        pendingGroup = "Эфир"
                        pendingLogo = null
                        pendingId = null
                        pendingTvgName = null
                        pendingUa = null
                        pendingRef = null
                    }
                }
            }

        return LoadedPlaylist(
            channels = channels,
            userAgent = playlistUa,
            referer = playlistRef
        )
    }
}
```[cite: 8]

### 3. `TvRepository.kt`
```kotlin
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

### 4. `AppStorage.kt`
```kotlin
package com.veux.player

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class AppStorage(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("veux_player_prefs", Context.MODE_PRIVATE)

    fun getPlaylists(): List<PlaylistEntry> {
        val raw = prefs.getString("playlists_json", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val name = obj.optString("name")
                    val url = obj.optString("url")
                    val ua = obj.optString("userAgent").ifBlank { null }
                    val ref = obj.optString("referer").ifBlank { null }
                    if (id.isNotBlank() && url.isNotBlank()) {
                        add(PlaylistEntry(id, name.ifBlank { "Плейлист" }, url, ua, ref))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun savePlaylists(list: List<PlaylistEntry>) {
        val arr = JSONArray()
        for (item in list) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("url", item.url)
            if (!item.userAgent.isNullOrBlank()) obj.put("userAgent", item.userAgent)
            if (!item.referer.isNullOrBlank()) obj.put("referer", item.referer)
            arr.put(obj)
        }
        prefs.edit().putString("playlists_json", arr.toString()).apply()
    }

    fun getActivePlaylistId(): String =
        prefs.getString("active_playlist_id", "") ?: ""

    fun setActivePlaylistId(id: String) {
        prefs.edit().putString("active_playlist_id", id).apply()
    }

    fun getEpgUrl(): String =
        prefs.getString("epg_url", DEFAULT_EPG_URL) ?: DEFAULT_EPG_URL

    fun setEpgUrl(url: String) {
        prefs.edit().putString("epg_url", url).apply()
    }

    fun getLastEpgUpdate(): Long =
        prefs.getLong("last_epg_update", 0L)

    fun setLastEpgUpdate(timestamp: Long) {
        prefs.edit().putLong("last_epg_update", timestamp).apply()
    }

    fun isShowClock(): Boolean =
        prefs.getBoolean("show_clock", true)

    fun setShowClock(show: Boolean) {
        prefs.edit().putBoolean("show_clock", show).apply()
    }

    fun getTimeZoneId(): String =
        prefs.getString("timezone_id", "Europe/Moscow") ?: "Europe/Moscow"

    fun setTimeZoneId(zoneId: String) {
        prefs.edit().putString("timezone_id", zoneId).apply()
    }

    fun getViewMode(): ViewMode {
        val raw = prefs.getString("view_mode", ViewMode.LIST.name) ?: ViewMode.LIST.name
        return try {
            ViewMode.valueOf(raw)
        } catch (_: Exception) {
            ViewMode.LIST
        }
    }

    fun setViewMode(mode: ViewMode) {
        prefs.edit().putString("view_mode", mode.name).apply()
    }

    fun isFillAspectRatio(): Boolean =
        prefs.getBoolean("aspect_fill", false)

    fun setFillAspectRatio(fill: Boolean) {
        prefs.edit().putBoolean("aspect_fill", fill).apply()
    }

    fun isPipEnabled(): Boolean =
        prefs.getBoolean("pip_enabled", true)

    fun setPipEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("pip_enabled", enabled).apply()
    }

    fun isAutoUpdateEnabled(): Boolean =
        prefs.getBoolean("auto_update_enabled", true)

    fun setAutoUpdateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("auto_update_enabled", enabled).apply()
    }

    fun getUpdateManifestUrl(): String =
        prefs.getString("update_manifest_url", DEFAULT_UPDATE_MANIFEST_URL)
            ?: DEFAULT_UPDATE_MANIFEST_URL

    fun setUpdateManifestUrl(url: String) {
        prefs.edit().putString("update_manifest_url", url).apply()
    }

    companion object {
        const val DEFAULT_EPG_URL = "https://example.com/epg.xml.gz"
        const val DEFAULT_UPDATE_MANIFEST_URL =
            "https://raw.githubusercontent.com/YOUR_USER/VeuxTV/main/update.json"
    }
}
```[cite: 14]

### 5. Ключевые оптимизации и вставка в `MainActivity.kt`

Чтобы не дублировать все 800 строк без надобности, вот точечные блоки для замены/добавления в твоём `MainActivity.kt`[cite: 12]:

1. **Поля состояния (добавить рядом с `currentIndex`):**
```kotlin
private var previousChannelIndex: Int? = null
private var activePlaylistUserAgent: String? = null
private var activePlaylistReferer: String? = null
private var isLowRamMode: Boolean = false
```[cite: 12]

2. **Лёгкий `ExoPlayer` и `DefaultLoadControl` в `onCreate(...)`:**
```kotlin
val am = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
isLowRamMode = am.isLowRamDevice

val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
    .setBufferDurationsMs(
        /* minBufferMs = */ if (isLowRamMode) 8_000 else 15_000,
        /* maxBufferMs = */ if (isLowRamMode) 20_000 else 40_000,
        /* bufferForPlaybackMs = */ 1_500,
        /* bufferForPlaybackAfterRebufferMs = */ 3_000
    )
    .setPrioritizeTimeOverSizeThresholds(true)
    .build()

trackSelector = DefaultTrackSelector(this).apply {
    parameters = buildUponParameters()
        .setForceHighestSupportedBitrate(false)
        .apply {
            if (isLowRamMode) {
                setMaxVideoSize(1280, 720) // защита от фризов на 1 ГБ ОЗУ
            } else {
                clearVideoSizeConstraints()
            }
        }
        .build()
}

player = ExoPlayer.Builder(this)
    .setTrackSelector(trackSelector)
    .setLoadControl(loadControl)
    .build()
```[cite: 12]

3. **Фабрика `MediaSource` с `User-Agent` / `Referer` (вставить в класс):**
```kotlin
private fun buildMediaSourceFactory(channel: TvChannel): androidx.media3.exoplayer.source.DefaultMediaSourceFactory {
    val activePlaylist = storage.getPlaylists()
        .firstOrNull { it.id == storage.getActivePlaylistId() }

    val ua = channel.userAgent?.takeIf { it.isNotBlank() }
        ?: activePlaylistUserAgent?.takeIf { it.isNotBlank() }
        ?: activePlaylist?.userAgent?.takeIf { it.isNotBlank() }
        ?: "VeuxPlayer/1.0"

    val ref = channel.referer?.takeIf { it.isNotBlank() }
        ?: activePlaylistReferer?.takeIf { it.isNotBlank() }
        ?: activePlaylist?.referer?.takeIf { it.isNotBlank() }

    val headers = buildMap {
        if (!ref.isNullOrBlank()) put("Referer", ref)
    }

    val dataSourceFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
        .setUserAgent(ua)
        .setDefaultRequestProperties(headers)
        .setAllowCrossProtocolRedirects(true)

    return androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this)
        .setDataSourceFactory(dataSourceFactory)
}
```[cite: 12]

4. **В `loadPlaylist()`:**
```kotlin
val reqHeaders = buildMap {
    active.userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
    active.referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
}
repository.loadPlaylist(active.url, reqHeaders)
    .onSuccess { loaded ->
        if (isFinishing || isDestroyed) return@onSuccess
        allChannels = loaded.channels
        activePlaylistUserAgent = loaded.userAgent ?: active.userAgent
        activePlaylistReferer = loaded.referer ?: active.referer
        rebuildCategoryIndex()
        syncDrawerAdapter()
        applyChannelFilter()
    }
```[cite: 12]

5. **В `playChannel(...)` + `Recall`:**
```kotlin
private fun recallPreviousChannel() {
    val prev = previousChannelIndex ?: return
    if (prev in allChannels.indices && prev != currentIndex) {
        playChannel(prev, 0)
    }
}
